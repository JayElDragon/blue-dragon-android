package com.zolaware.reblue;

import android.content.Context;
import android.content.SharedPreferences;
import android.graphics.drawable.GradientDrawable;
import android.os.Handler;
import android.os.Looper;
import android.os.PowerManager;
import android.os.SystemClock;
import android.provider.Settings;
import android.view.View;
import android.widget.FrameLayout;
import android.widget.ImageView;

/** Lightweight title backdrop: one bitmap, slow drift and a composited glow at 20 Hz. */
final class AnimatedBackdrop extends FrameLayout implements SharedPreferences.OnSharedPreferenceChangeListener {
  private final ImageView image;
  private final View glow;
  private final SkyMotionView sky;
  private final Handler handler=new Handler(Looper.getMainLooper());
  private boolean attached,active=true;
  private final long epoch=SystemClock.uptimeMillis();
  private final Runnable tick=new Runnable(){public void run(){
    if(!attached||!active||getWindowVisibility()!=VISIBLE)return;
    if(!motionAllowed()){
      image.setScaleX(1.02f);image.setScaleY(1.02f);image.setTranslationX(0);image.setTranslationY(0);glow.setAlpha(0);sky.frame(0,false);
      // Check battery saver without maintaining animation frames.
      handler.postDelayed(this,1500);return;
    }
    double t=(SystemClock.uptimeMillis()-epoch)/1000.0;
    image.setScaleX(1.065f);image.setScaleY(1.065f);
    image.setTranslationX((float)Math.sin(t*.12)*PortUi.dp(getContext(),10));
    image.setTranslationY((float)Math.sin(t*.16)*PortUi.dp(getContext(),6));
    sky.frame(t,true);
    glow.setAlpha(.025f+.025f*(float)((Math.sin(t*.55)+1)*.5));
    handler.postDelayed(this,50);
  }};
  AnimatedBackdrop(Context c){
    super(c);setImportantForAccessibility(IMPORTANT_FOR_ACCESSIBILITY_NO_HIDE_DESCENDANTS);
    image=new ImageView(c);image.setImageResource(R.drawable.launcher_background);image.setScaleType(ImageView.ScaleType.CENTER_CROP);
    addView(image,new LayoutParams(-1,-1));
    sky=new SkyMotionView(c);addView(sky,new LayoutParams(-1,-1));
    glow=new View(c);GradientDrawable light=new GradientDrawable(GradientDrawable.Orientation.TL_BR,new int[]{0x00000000,0xFF44C9FF,0x00000000});
    light.setGradientType(GradientDrawable.RADIAL_GRADIENT);light.setGradientCenter(.76f,.25f);light.setGradientRadius(PortUi.dp(c,600));
    glow.setBackground(light);glow.setAlpha(0);addView(glow,new LayoutParams(-1,-1));
  }
  private boolean motionAllowed(){
    if(!PortSettings.prefs(getContext()).getBoolean("animate_menu",true))return false;
    PowerManager pm=(PowerManager)getContext().getSystemService(Context.POWER_SERVICE);
    if(pm!=null&&pm.isPowerSaveMode())return false;
    return Settings.Global.getFloat(getContext().getContentResolver(),Settings.Global.ANIMATOR_DURATION_SCALE,1f)>0;
  }
  void setActive(boolean value){active=value;handler.removeCallbacks(tick);if(value&&attached)handler.post(tick);}
  @Override public void onSharedPreferenceChanged(SharedPreferences p,String key){if("animate_menu".equals(key))setActive(active);}
  @Override protected void onAttachedToWindow(){super.onAttachedToWindow();attached=true;PortSettings.prefs(getContext()).registerOnSharedPreferenceChangeListener(this);setActive(active);}
  @Override protected void onDetachedFromWindow(){attached=false;handler.removeCallbacks(tick);PortSettings.prefs(getContext()).unregisterOnSharedPreferenceChangeListener(this);super.onDetachedFromWindow();}
  @Override protected void onWindowVisibilityChanged(int visibility){super.onWindowVisibilityChanged(visibility);if(handler!=null&&tick!=null){handler.removeCallbacks(tick);if(visibility==VISIBLE&&active&&attached)handler.post(tick);}}
}
