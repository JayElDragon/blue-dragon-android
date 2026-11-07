package com.zolaware.reblue;

import android.content.Context;
import android.graphics.*;
import android.view.View;

/** Small static geometry animated only by the launcher's bounded tick. */
final class SkyMotionView extends View {
  private final Paint cloud=new Paint(Paint.ANTI_ALIAS_FLAG),star=new Paint(Paint.ANTI_ALIAS_FLAG);
  private final Path wisp=new Path();
  private final float[] xs=new float[22],ys=new float[22],sizes=new float[22];
  private double time;private boolean motion=true;
  SkyMotionView(Context c){super(c);setImportantForAccessibility(IMPORTANT_FOR_ACCESSIBILITY_NO);java.util.Random random=new java.util.Random(852);
    for(int i=0;i<xs.length;i++){xs[i]=random.nextFloat();ys[i]=.04f+random.nextFloat()*.63f;sizes[i]=.6f+random.nextFloat()*.7f;}star.setColor(0xFFD1F4FF);
  }
  void frame(double value,boolean enabled){time=value;motion=enabled;invalidate();}
  @Override protected void onSizeChanged(int w,int h,int oldw,int oldh){
    if(w<=0||h<=0)return;
    cloud.setShader(new LinearGradient(0,0,0,h,new int[]{0x00ADCFFF,0x88CFB5F7,0x00F5D7FF},new float[]{0,.56f,1},Shader.TileMode.CLAMP));
    wisp.reset();wisp.moveTo(-w*.4f,h*.62f);wisp.cubicTo(w*.15f,h*.25f,w*.45f,h*.92f,w*1.4f,h*.39f);wisp.lineTo(w*1.4f,h*.59f);wisp.cubicTo(w*.55f,h*1.05f,w*.13f,h*.42f,-w*.4f,h*.83f);wisp.close();
  }
  @Override protected void onDraw(Canvas c){if(!motion)return;
    cloud.setAlpha(27);c.save();c.translate((float)Math.sin(time*.065)*getWidth()*.11f,(float)Math.sin(time*.09)*getHeight()*.025f);c.drawPath(wisp,cloud);c.restore();
    cloud.setAlpha(17);c.save();c.translate(-(float)Math.sin(time*.055+.8)*getWidth()*.08f,-getHeight()*.30f);c.drawPath(wisp,cloud);c.restore();
    float density=getResources().getDisplayMetrics().density;
    for(int i=0;i<xs.length;i++){float pulse=(float)((Math.sin(time*(.65+i*.018)+i*1.7)+1)*.5);star.setAlpha((int)(25+95*pulse));c.drawCircle(xs[i]*getWidth()+(float)Math.sin(time*.11+i)*2*density,ys[i]*getHeight(),sizes[i]*density,star);}
  }
}
