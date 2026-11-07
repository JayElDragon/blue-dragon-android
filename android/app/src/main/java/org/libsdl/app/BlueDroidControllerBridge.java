package org.libsdl.app;

/** Public app bridge for the vendored SDL3 package-private joystick entry points. */
public final class BlueDroidControllerBridge {
  private BlueDroidControllerBridge(){}
  public static void nativeAddJoystick(int id,String name,String desc,int vendor,int product,int buttons,int axes,int axisMask,int hats,boolean rumble,boolean rgb){
    SDLControllerManager.nativeAddJoystick(id,name,desc,vendor,product,buttons,axes,axisMask,hats,rumble,rgb,false,false);
  }
  public static void onNativePadDown(int id,int key){SDLControllerManager.onNativePadDown(id,key,0);}
  public static void onNativePadUp(int id,int key){SDLControllerManager.onNativePadUp(id,key,0);}
  public static void onNativeJoy(int id,int axis,float value){SDLControllerManager.onNativeJoy(id,axis,value);}
  public static void onNativeHat(int id,int hat,int x,int y){SDLControllerManager.onNativeHat(id,hat,x,y);}
}
