"""Build and verify a small self-contained Android Java project, with no Gradle or network.

Usage: python build.py PATH_TO_PROJECT OUTPUT.apk [--sdk PATH_TO_SDK]
Requires Python 3.10+, JDK 17, Android SDK platform 35 and Build Tools 36 or 34.
The sibling private-signing directory holds a unique local test key. Keep it private.
"""
import argparse
from hashlib import sha256
from pathlib import Path
from tempfile import TemporaryDirectory
import os
import secrets
import shutil
import subprocess
import sys
from xml.etree import ElementTree as ET
import zipfile

ROOT = Path(__file__).resolve().parent


def run(*args, directory=ROOT):
    # Windows aapt2 opens some arguments through its ANSI path API.
    command = [str(s.relative_to(directory) if isinstance(s, Path) and
                   s.is_relative_to(directory) else s) for s in args]
    result = subprocess.run(command, cwd=directory, capture_output=True,
                            creationflags=getattr(subprocess, "CREATE_NO_WINDOW", 0))
    for stream, data in ((sys.stdout, result.stdout), (sys.stderr, result.stderr)):
        if data:
            stream.buffer.write(data)
            stream.flush()
    result.check_returncode()


def signing_key():
    folder = ROOT / "private-signing"
    folder.mkdir(mode=0o700, exist_ok=True)
    password = folder / "pass.txt"
    store = folder / "test.p12"
    if not store.exists():
        if not password.exists():
            with password.open("x", encoding="ascii") as stream:
                stream.write(secrets.token_urlsafe(32))
            password.chmod(0o600)
        run("keytool", "-genkeypair", "-storetype", "PKCS12", "-keystore", store,
            "-storepass:file", password, "-keyalg", "RSA", "-keysize", "3072",
            "-validity", "9000", "-alias", "local",
            "-dname", "CN=Personal Android Test Build")
        store.chmod(0o600)
    if not password.is_file():
        raise SystemExit("Signing key exists but its password file is missing. Restore it first.")
    return store, password


def build(project, output, sdk, tmp):
    if output.suffix.lower() != ".apk":
        raise SystemExit("Please supply a .apk output path.")
    if not str(project).isascii():
        staged = tmp / "input"
        staged.mkdir()
        for subdir in ("src", "res", "assets"):
            if (project / subdir).is_dir():
                shutil.copytree(project / subdir, staged / subdir)
        shutil.copyfile(project / "AndroidManifest.xml", staged / "AndroidManifest.xml")
        project = staged
    platform = sdk / "platforms" / "android-35" / "android.jar"
    versions = ("36.0.0", "35.0.1", "35.0.0", "34.0.0")
    tools = next((sdk / "build-tools" / v for v in versions
                  if (sdk / "build-tools" / v / "lib" / "d8.jar").is_file()), None)
    if not platform.is_file() or not tools:
        raise SystemExit(f"Missing Android 35 platform or Build Tools 34-36 in {sdk}")
    exe = ".exe" if os.name == "nt" else ""
    aapt = tools / ("aapt2" + exe)
    align = tools / ("zipalign" + exe)
    signer = tools / "lib" / "apksigner.jar"
    manifest = project / "AndroidManifest.xml"
    uses_sdk = ET.parse(manifest).getroot().find("uses-sdk")
    if uses_sdk is None:
        raise SystemExit("Add uses-sdk with minSdkVersion and targetSdkVersion.")
    minimum = str(int(uses_sdk.attrib["{http://schemas.android.com/apk/res/android}minSdkVersion"]))
    generated = tmp / "gen"
    classes = tmp / "classes"
    dex = tmp / "dex"
    for folder in (generated, classes, dex):
        folder.mkdir()
    base = tmp / "base.apk"
    resources = tmp / "resources.zip"
    run(aapt, "compile", "--dir", project / "res", "-o", resources)
    assets = ["-A", project / "assets"] if (project / "assets").is_dir() else []
    run(aapt, "link", "-o", base, "-I", platform, "--manifest", manifest,
        "--java", generated, "--auto-add-overlay", *assets, resources)
    files = sorted((project / "src").rglob("*.java")) + sorted(generated.rglob("*.java"))
    arg_file = tmp / "sources.txt"
    arg_file.write_text("".join(f'"{s.as_posix()}"\n' for s in files), encoding="utf-8")
    bootclasspath = os.pathsep.join([str(platform), str(tools / "core-lambda-stubs.jar")])
    run("javac", "-J-Dfile.encoding=UTF-8", "-g:none", "-encoding", "UTF-8", "-proc:none",
        "-source", "8", "-target", "8", "-bootclasspath", bootclasspath, "-d", classes,
        "@" + str(arg_file))
    class_jar = tmp / "classes.jar"
    with zipfile.ZipFile(class_jar, "w") as archive:
        for f in sorted(classes.rglob("*.class")):
            archive.write(f, f.relative_to(classes).as_posix())
    run("java", "-cp", tools / "lib" / "d8.jar", "com.android.tools.r8.D8",
        "--release", "--lib", platform, "--min-api", minimum, "--output", dex, class_jar)
    with zipfile.ZipFile(base, "a") as archive:
        for f in sorted(dex.glob("classes*.dex")):
            archive.write(f, f.name, compress_type=zipfile.ZIP_DEFLATED, compresslevel=9)
    aligned = tmp / "aligned.apk"
    run(align, "-f", "4", base, aligned)
    store, password = signing_key()
    signed = tmp / "signed.apk"
    run("java", "-jar", signer, "sign", "--ks", store, "--ks-key-alias", "local",
        "--ks-pass", "file:" + str(password), "--v4-signing-enabled", "false",
        "--out", signed, aligned)
    run("java", "-jar", signer, "verify", "--verbose", "--print-certs", signed)
    run(align, "-c", "4", signed)
    with zipfile.ZipFile(signed) as archive:
        if archive.testzip() or not {"AndroidManifest.xml", "classes.dex", "resources.arsc"} <= set(archive.namelist()):
            raise SystemExit("APK failed structural verification.")
    output.parent.mkdir(parents=True, exist_ok=True)
    shutil.copyfile(signed, output)
    print(f"OK: {output} ({output.stat().st_size} bytes)")
    print(f"SHA-256: {sha256(output.read_bytes()).hexdigest()}")


def main():
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument("project", type=Path)
    parser.add_argument("apk", type=Path)
    parser.add_argument("--sdk", type=Path, default=os.getenv("ANDROID_HOME") or
                        os.getenv("ANDROID_SDK_ROOT") or Path(os.getenv("LOCALAPPDATA", ".")) / "Android" / "Sdk")
    args = parser.parse_args()
    with TemporaryDirectory(prefix="stage-", dir=ROOT) as scratch:
        build(args.project.resolve(), args.apk.resolve(), args.sdk.resolve(), Path(scratch))


if __name__ == "__main__":
    try:
        main()
    except subprocess.CalledProcessError as error:
        sys.exit(f"Command failed: {error.cmd[0]} ({error.returncode})")
