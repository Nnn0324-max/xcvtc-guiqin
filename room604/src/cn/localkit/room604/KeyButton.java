package cn.localkit.room604;

import android.content.Context;
import android.graphics.*;
import android.view.View;

final class KeyButton extends View {
    private final Paint p=new Paint(Paint.ANTI_ALIAS_FLAG);
    private float open;
    private final Path lock=new Path();
    KeyButton(Context ctx) {
        super(ctx);
        setContentDescription("点按开门");
        setFocusable(true);
        setClickable(true);
    }
    @Override public CharSequence getAccessibilityClassName() { return "android.widget.Button"; }
    public void progress(float value){open=value;invalidate();}
    @Override protected void drawableStateChanged(){super.drawableStateChanged();invalidate();}
    @Override protected void onDraw(Canvas c) {
        float s=Math.min(getWidth(),getHeight())/192f;
        c.save();
        c.translate(getWidth()/2f,getHeight()/2f);
        c.scale(s,s);
        p.setColor(0xffffffff);p.setStyle(Paint.Style.FILL);
        p.setShader(new RadialGradient(0,0,96,new int[]{0x66ffb564,0x26ffa862,0x00ffbd7a},
                     new float[]{0,.64f,1},Shader.TileMode.CLAMP));
        c.drawCircle(0,0,96,p);
        p.setShader(null);p.setStyle(Paint.Style.STROKE);p.setStrokeWidth(1);
        p.setColor(isFocused()?0xffffdb94:0x40ffc07a);c.drawCircle(0,0,81+open*6,p);
        p.setColor(0x99ffcd8d);c.drawCircle(0,0,72+open*2,p);
        float z=isPressed()?.955f:1f;
        c.scale(z,z);
        p.setStyle(Paint.Style.FILL);p.setColor(0xffffffff);
        p.setShader(new LinearGradient(-28,-64,28,65,0xffffe5b5,0xffffad66,Shader.TileMode.CLAMP));
        c.drawCircle(0,0,64,p);p.setShader(null);
        p.setColor(0x66fff9dd);p.setStyle(Paint.Style.STROKE);p.setStrokeWidth(1);
        c.drawCircle(0,0,63.2f,p);
        p.setStrokeCap(Paint.Cap.ROUND);p.setStrokeJoin(Paint.Join.ROUND);
        p.setColor(0xff362d33);p.setStrokeWidth(4.4f);
        c.save();c.rotate(open*-28,-13,-3);
        lock.reset();lock.moveTo(-13,0);lock.lineTo(-13,-13);
        lock.cubicTo(-13,-31,13,-31,13,-13);lock.lineTo(13,-3-open*8);
        c.drawPath(lock,p);c.restore();
        RectF body=new RectF(-21,-5,21,25);
        p.setStyle(Paint.Style.FILL);p.setColor(0xffffcd8e);c.drawRoundRect(body,8,8,p);
        p.setColor(0xff362d33);p.setStyle(Paint.Style.STROKE);c.drawRoundRect(body,8,8,p);
        p.setStyle(Paint.Style.FILL);c.drawCircle(0,8,3.7f,p);
        c.drawLine(0,9,0,14,p);
        c.restore();
    }
}
