package com.zolaware.reblue;

import android.content.Context;
import android.view.Display;
import android.view.Window;
import android.view.WindowManager;

final class DisplayRefresh {
  static int targetFor(Context context) {
    return context instanceof MainActivity ? ((MainActivity)context).displayTarget() : PortSettings.selectedFps(context);
  }
  static void apply(Window window,int target) {
    if(window==null)return;
    Display display=window.getDecorView().getDisplay();
    if(display==null)return;
    Display.Mode current=display.getMode();
    Display.Mode[] modes=display.getSupportedModes();
    float[] rates=new float[modes.length];
    for(int i=0;i<modes.length;i++)
      rates[i]=modes[i].getPhysicalWidth()==current.getPhysicalWidth()&&modes[i].getPhysicalHeight()==current.getPhysicalHeight()?modes[i].getRefreshRate():0;
    int index=DisplayRatePolicy.choose(rates,target);
    int id=index>=0?modes[index].getModeId():0;
    float hz=index>=0?rates[index]:0;
    WindowManager.LayoutParams attributes=window.getAttributes();
    if(attributes.preferredDisplayModeId==id&&Math.abs(attributes.preferredRefreshRate-hz)<0.01f)return;
    attributes.preferredDisplayModeId=id;
    attributes.preferredRefreshRate=hz;
    window.setAttributes(attributes);
    android.util.Log.i("BlueDroid","Display request target="+target+" FPS, mode="+id+", refresh="+hz+" Hz");
  }
}
