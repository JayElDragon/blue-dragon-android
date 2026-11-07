package com.zolaware.reblue;

import android.app.Activity;
import android.os.Build;
import android.view.View;
import android.view.Window;
import android.view.WindowInsets;
import android.view.WindowInsetsController;
import android.view.WindowManager;

/** Use the whole current display; reapply after a picker, focus change or resume. */
final class Fullscreen {
  static void apply(Activity activity){
    Window window=activity.getWindow();
    window.clearFlags(WindowManager.LayoutParams.FLAG_FORCE_NOT_FULLSCREEN);
    window.addFlags(WindowManager.LayoutParams.FLAG_FULLSCREEN);
    WindowManager.LayoutParams attributes=window.getAttributes();
    attributes.layoutInDisplayCutoutMode=Build.VERSION.SDK_INT>=30
      ?WindowManager.LayoutParams.LAYOUT_IN_DISPLAY_CUTOUT_MODE_ALWAYS
      :WindowManager.LayoutParams.LAYOUT_IN_DISPLAY_CUTOUT_MODE_SHORT_EDGES;
    window.setAttributes(attributes);
    window.getDecorView().setSystemUiVisibility(View.SYSTEM_UI_FLAG_FULLSCREEN
      |View.SYSTEM_UI_FLAG_HIDE_NAVIGATION|View.SYSTEM_UI_FLAG_IMMERSIVE_STICKY
      |View.SYSTEM_UI_FLAG_LAYOUT_FULLSCREEN|View.SYSTEM_UI_FLAG_LAYOUT_HIDE_NAVIGATION
      |View.SYSTEM_UI_FLAG_LAYOUT_STABLE);
    if(Build.VERSION.SDK_INT>=30){
      window.setDecorFitsSystemWindows(false);
      WindowInsetsController controller=window.getInsetsController();
      if(controller!=null){
        controller.setSystemBarsBehavior(WindowInsetsController.BEHAVIOR_SHOW_TRANSIENT_BARS_BY_SWIPE);
        controller.hide(WindowInsets.Type.systemBars());
      }
    }
  }
}
