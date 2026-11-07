package com.zolaware.reblue;

import android.os.Handler;
import android.os.Looper;
import android.view.InputDevice;
import android.view.KeyEvent;
import android.view.MotionEvent;
import android.view.View;

/** Converts joystick motion into ordinary Android focus navigation, with bounded repeat. */
final class GamepadNavigation {
  private final View root;
  private final Handler handler=new Handler(Looper.getMainLooper());
  private int direction=0;
  private final Runnable repeat=new Runnable(){public void run(){if(direction!=0){move(direction);handler.postDelayed(this,160);}}};
  GamepadNavigation(View root){this.root=root;prepareFocus(root);}
  // Buttons must not consume the first tap just to acquire focus. Controller
  // navigation explicitly leaves Android touch mode when it requests focus.
  private static void prepareFocus(View view){
    if(view instanceof android.widget.ScrollView||view instanceof android.widget.HorizontalScrollView)view.setFocusable(false);
    else if(view.isFocusable()&&!(view instanceof android.widget.EditText))view.setFocusableInTouchMode(false);
    if(view instanceof android.view.ViewGroup){android.view.ViewGroup group=(android.view.ViewGroup)view;for(int i=0;i<group.getChildCount();i++)prepareFocus(group.getChildAt(i));}
  }
  void ensureFocus(){
    View current=root.findFocus();
    if(current!=null&&current.isShown()&&current.isEnabled()&&(current.isClickable()||current instanceof android.widget.SeekBar))return;
    java.util.ArrayList<View> views=new java.util.ArrayList<>();root.addFocusables(views,View.FOCUS_FORWARD,View.FOCUSABLES_ALL);
    for(View view:views)if(view.isShown()&&view.isEnabled()&&(view.isClickable()||view instanceof android.widget.SeekBar)){view.requestFocusFromTouch();return;}
  }
  boolean key(KeyEvent event){
    int code=event.getKeyCode();
    int d=code==KeyEvent.KEYCODE_DPAD_UP?View.FOCUS_UP:code==KeyEvent.KEYCODE_DPAD_DOWN?View.FOCUS_DOWN:code==KeyEvent.KEYCODE_DPAD_LEFT?View.FOCUS_LEFT:code==KeyEvent.KEYCODE_DPAD_RIGHT?View.FOCUS_RIGHT:0;
    if(d!=0){if(event.getAction()==KeyEvent.ACTION_DOWN)move(d);return true;}
    if(code==KeyEvent.KEYCODE_BUTTON_A||code==KeyEvent.KEYCODE_DPAD_CENTER){
      if(event.getAction()==KeyEvent.ACTION_DOWN&&event.getRepeatCount()==0){ensureFocus();View focus=root.findFocus();if(focus!=null)focus.performClick();}return true;
    }
    return false;
  }
  boolean motion(MotionEvent event){
    if((event.getSource()&InputDevice.SOURCE_JOYSTICK)!=InputDevice.SOURCE_JOYSTICK || event.getActionMasked()!=MotionEvent.ACTION_MOVE)return false;
    float x=event.getAxisValue(MotionEvent.AXIS_HAT_X),y=event.getAxisValue(MotionEvent.AXIS_HAT_Y);
    if(Math.abs(x)<.5f && Math.abs(y)<.5f){x=event.getAxisValue(MotionEvent.AXIS_X);y=event.getAxisValue(MotionEvent.AXIS_Y);}
    int next=0;
    if(Math.max(Math.abs(x),Math.abs(y))>.55f)next=Math.abs(x)>Math.abs(y)?(x>0?View.FOCUS_RIGHT:View.FOCUS_LEFT):(y>0?View.FOCUS_DOWN:View.FOCUS_UP);
    if(next!=direction){handler.removeCallbacks(repeat);direction=next;if(next!=0){move(next);handler.postDelayed(repeat,350);}}
    return true;
  }
  private void move(int d){
    View focused=root.findFocus();
    if(focused==null){if(root instanceof android.view.ViewGroup){View first=android.view.FocusFinder.getInstance().findNextFocus((android.view.ViewGroup)root,null,d);if(first!=null)first.requestFocusFromTouch();else ensureFocus();}return;}
    int key=d==View.FOCUS_UP?KeyEvent.KEYCODE_DPAD_UP:d==View.FOCUS_DOWN?KeyEvent.KEYCODE_DPAD_DOWN:d==View.FOCUS_LEFT?KeyEvent.KEYCODE_DPAD_LEFT:KeyEvent.KEYCODE_DPAD_RIGHT;
    if(focused instanceof android.widget.SeekBar){
      focused.dispatchKeyEvent(new KeyEvent(KeyEvent.ACTION_DOWN,key));focused.dispatchKeyEvent(new KeyEvent(KeyEvent.ACTION_UP,key));return;
    }
    View next=focused.focusSearch(d);if(next!=null)next.requestFocusFromTouch();
  }
  void stop(){direction=0;handler.removeCallbacks(repeat);}
  private static MainActivity mainActivity(android.content.Context context){
    while(context instanceof android.content.ContextWrapper && !(context instanceof MainActivity)){android.content.Context next=((android.content.ContextWrapper)context).getBaseContext();if(next==context)break;context=next;}
    return context instanceof MainActivity?(MainActivity)context:null;
  }
  static void wireDialog(android.app.AlertDialog dialog){
    android.view.Window window=dialog.getWindow();
    GamepadNavigation navigation=new GamepadNavigation(window.getDecorView());
    android.view.Window.Callback original=window.getCallback();
    // A decor OnGenericMotionListener runs AFTER children; a focused Spinner or
    // ScrollView can swallow joystick axes before it. Intercept at the window.
    android.view.Window.Callback callback=(android.view.Window.Callback)java.lang.reflect.Proxy.newProxyInstance(
      GamepadNavigation.class.getClassLoader(),new Class<?>[]{android.view.Window.Callback.class},(proxy,method,args)->{
        if("dispatchTouchEvent".equals(method.getName())&&((MotionEvent)args[0]).getActionMasked()==MotionEvent.ACTION_DOWN){MainActivity activity=mainActivity(dialog.getContext());if(activity!=null)activity.revealTouchMenu();}
        if("onWindowFocusChanged".equals(method.getName())&&Boolean.FALSE.equals(args[0]))navigation.stop();
        if("dispatchGenericMotionEvent".equals(method.getName())&&navigation.motion((MotionEvent)args[0]))return true;
        if("dispatchKeyEvent".equals(method.getName())){
          KeyEvent event=(KeyEvent)args[0];int key=event.getKeyCode();
          if(event.getAction()==KeyEvent.ACTION_DOWN&&MainActivity.isControllerKey(event)){
            MainActivity activity=mainActivity(dialog.getContext());if(activity!=null)activity.hideTouchMenuForController();
          }
          if(key==KeyEvent.KEYCODE_BUTTON_B){if(event.getAction()==KeyEvent.ACTION_UP)dialog.dismiss();return true;}
          if(navigation.key(event))return true;
        }
        try{return method.invoke(original,args);}catch(java.lang.reflect.InvocationTargetException e){throw e.getCause();}
      });
    window.setCallback(callback);
    window.getDecorView().post(navigation::ensureFocus);
    dialog.setOnDismissListener(d->{navigation.stop();if(window.getCallback()==callback)window.setCallback(original);});
  }
}
