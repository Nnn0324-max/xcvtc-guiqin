package cn.localkit.room604;

import android.content.Context;
import android.graphics.*;
import android.view.View;
import java.util.Random;

/** A dusk skyline drawn in dp-independent coordinates. No bitmap assets or background timers. */
final class Courtyard extends View {
    static final int BASE=0xff0f192d;
    private final Paint p=new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Path shape=new Path();
    private Canvas c;
    private final Random rnd=new Random();
    private float light;
    private float horizon;
    Courtyard(Context ctx) {
        super(ctx);
        setImportantForAccessibility(IMPORTANT_FOR_ACCESSIBILITY_NO);
    }
    void setHorizon(float y) { if(horizon!=y){horizon=y;invalidate();} }
    void setLight(float v) { light=v;invalidate(); }
    private void ink(int color){p.setShader(null); p.setColor(color); p.setStyle(Paint.Style.FILL);}
    private void box(float x,float y,float w,float h,int color){ink(color);c.drawRect(x,y,x+w,y+h,p);}
    private void line(float x,float y,float u,float v,float w,int color){
        ink(color);p.setStrokeWidth(w);c.drawLine(x,y,u,v,p);
    }
    private void dot(float x,float y,float r,int color){ink(color);c.drawCircle(x,y,r,p);}
    private void poly(int color,float... xy){
        ink(color);shape.reset();shape.moveTo(xy[0],xy[1]);
        for (int i=2;i<xy.length;i+=2) shape.lineTo(xy[i],xy[i+1]);
        shape.close();c.drawPath(shape,p);
    }
    private void glow(float x,float y,float r,int color){
        ink(0xffffffff);
        p.setShader(new RadialGradient(x,y,r,color,color & 0xffffff,Shader.TileMode.CLAMP));
        c.drawCircle(x,y,r,p);
    }
    private void star(float x,float y,float r){
        poly(0xfff9e9ca,x,y-r,x+r*.19f,y-r*.15f,x+r*.82f,y,x+r*.19f,y+r*.15f,
             x,y+r,x-r*.19f,y+r*.15f,x-r*.82f,y,x-r*.19f,y-r*.15f);
    }
    private void tree(float x,float y,float h,int col){
        box(x-h*.018f,y-h*.66f,h*.036f,h*.66f,col);
        for(int j=0;j<6;j++){
            float w=h*(.074f+.02f*j),b=y-h*(.71f-.11f*j);
            poly(col,x,b-h*.29f,x+w,b,x+.65f*w,b-1.8f,x+w*.78f,b+1,x-w*.88f,b+.7f,x-w*.64f,b-2,x-w,b);
        }
    }
    private void block(float x,float y,int cols,int floors,float sz,boolean main){
        float w=cols*sz+8, h=floors*sz*.84f+7;
        int side=main?0xff222b48:0xff343a59,face=main?0xff39405c:0xff444863;
        poly(side,x-11,y+4,x,y,x,y+h,x-11,y+h+3);
        box(x,y,w,h,face);
        box(x-2,y-3,w+4,4,side);
        line(x-2,y-3,x+w+2,y-3,.8f,0xffda9476);
        box(x+6,y-8,w*.23f,5,side);
        box(x+8,y-10,w*.23f-4,2,face);
        line(x+w-7,y,x+w-7,y-14,.8f,side);
        line(x+w-11,y-11,x+w-3,y-11,.6f,side);
        line(x+w-11,y-9,x+w-3,y-9,.5f,side);
        for (int j=0;j<floors;j++){
            float yy=y+4+j*sz*.84f;
            for(int i=0;i<cols;i++){
                float xx=x+4+i*sz;
                boolean special=main && j==0 && i==3;
                boolean lit=special||rnd.nextFloat()<.32f;
                int col=lit?(special?0xffffcf85:rnd.nextBoolean()?0xffefb57e:0xffbb8975):0xff242f4d;
                if(special&&light>0)col=Color.argb(255,255,207+(int)(43*light),133+(int)(73*light));
                box(xx,yy,sz*.67f,sz*.54f,0xff202841);
                box(xx+.65f,yy+.6f,sz*.67f-1.3f,sz*.54f-1.1f,col);
                line(xx+sz*.32f,yy,xx+sz*.32f,yy+sz*.55f,.7f,side);
                if(lit)glow(xx+sz*.31f,yy+sz*.23f,special?16+light*16:6,special?0x88ffb959:0x44ffa65d);
            }
            box(x-.6f,yy+sz*.56f,w+1,1.6f,side);
            line(x,yy+sz*.55f,x+w,yy+sz*.55f,.42f,0xff976e6d);
        }
    }
    @Override protected void onDraw(Canvas canvas){
        c=canvas;
        c.drawColor(BASE);
        float w=getWidth(),scale=w/390f;
        if(w<=0||getHeight()<=0)return;
        float y0=horizon==0?getHeight()*.50f:horizon;
        float sy=Math.min(scale,y0/286f);
        c.save();c.translate(w*.5f,y0);c.scale(sy,sy);c.translate(-195,-360);
        float top=360-y0/sy,low=195-w/(sy*2f)-4,high=390-low;
        c.clipRect(low,top,high,359);
        rnd.setSeed(604);
        ink(0xffffffff);
        p.setShader(new LinearGradient(0,top,0,355,new int[]{0xff111c35,0xff223461,0xff595d96,0xffc48798,0xffffb776,0xfff3a274},
               new float[]{0,.39f,.6f,.73f,.85f,1},Shader.TileMode.CLAMP));
        c.drawRect(low,top-1,high,357,p);
        glow(275,292,120,0x66ffd385);
        for(int n=0;n<98;n++) {
            float x=rnd.nextFloat()*390, y=top+rnd.nextFloat()*(233-top);
            if ((x<135||x>255||y<55)&&y>top+22)
                dot(x,y,rnd.nextFloat()*.65f+.2f,Color.argb(70+rnd.nextInt(147),245,244,254));
        }
        star(67,158,3.6f);star(264,78,2.6f);star(333,174,2.5f);star(87,90,1.8f);
        glow(303,129,54,0x55ffdeaa);
        Path moon=new Path(),shadow=new Path();
        moon.addCircle(303,129,15,Path.Direction.CW);
        shadow.addCircle(309,122,14.8f,Path.Direction.CW);
        moon.op(shadow,Path.Op.DIFFERENCE);ink(0xffffeac0);c.drawPath(moon,p);
        for(float[] cloud:new float[][]{{-21,203,80},{30,217,90},{241,219,60},{299,195,100},{330,235,98},{67,239,51}}){
            float x=cloud[0],y=cloud[1],len=cloud[2];
            poly(0x33ffe0c9,x,y,x+len*.32f,y-1,x+len*.5f,y-4,x+len*.76f,y-2,x+len,y,x+len*.29f,y+.6f);
            line(x+10,y+3,x+len*.62f,y+3,.65f,0x48ffd7b8);
        }
        poly(0xff83668a,low,244,10,231,45,252,88,242,120,262,162,249,217,271,280,248,320,261,362,235,high,246,high,353,low,353);
        poly(0xff5b587d,low,268,40,260,96,277,143,268,211,287,259,269,294,254,314,261,high,253,high,356,low,356);
        for(int i=0;i<41;i++){
            float x=i*10-8,yy=282+rnd.nextFloat()*17;
            box(x,yy,15,41,0xff454966);
            if(i%2==0)box(x+5,yy+4,2,2,0xffffbd72);
        }
        block(31,268,7,5,12,false);
        block(118,284,6,4,11,false);
        block(315,260,8,6,13,false);
        block(208,245,8,6,14,true);
        for(int i=0;i<18;i++)tree(rnd.nextFloat()*391,352,25+rnd.nextFloat()*24,0xff202b47);
        for(int i=0;i<9;i++){
            float x=i*50;
            line(x,329,x,339,1.3f,0xff17243e);
            line(x,330,x+50,330,1.2f,0xff17243e);
            line(x,334,x+50,334,.8f,0xff17243e);
        }
        for (float x:new float[]{85,178,312}){
            line(x,342,x,301,1.9f,0xff17233d);
            box(x-3,300,6,2,0xff192038);
            dot(x,299,2.6f,0xffffd493);glow(x,299,16,0x99ffab5b);
        }
        for(int i=0;i<30;i++)dot(rnd.nextFloat()*390,349,6+rnd.nextFloat()*12,0xff17233b);
        tree(8,350,123,0xff1d2844);tree(39,352,89,0xff17243e);
        tree(382,350,114,0xff16233e);tree(356,353,72,0xff14213a);
        tree(61,360,51,0xff131f37);tree(335,358,62,0xff131f37);
        poly(BASE,low,306,34,330,100,345,181,347,290,340,356,334,high,315,high,361,low,361);
        ink(0xffffffff);p.setShader(new LinearGradient(0,301,0,356,0x000f192d,BASE,Shader.TileMode.CLAMP));
        c.drawRect(low,301,high,361,p);
        c.restore();
        c=null;
    }
}
