package com.zolaware.reblue;

import android.app.Activity;
import android.content.pm.ActivityInfo;

/** Landscape policy shared by setup and SDL, independent of Android rotation lock. */
final class ScreenOrientation {
  static void apply(Activity activity) {
    String choice=PortSettings.prefs(activity).getString("screen_orientation","landscape");
    int orientation="reverse".equals(choice)?ActivityInfo.SCREEN_ORIENTATION_REVERSE_LANDSCAPE:
        "sensor".equals(choice)?ActivityInfo.SCREEN_ORIENTATION_SENSOR_LANDSCAPE:
        ActivityInfo.SCREEN_ORIENTATION_LANDSCAPE;
    if(activity.getRequestedOrientation()!=orientation)activity.setRequestedOrientation(orientation);
  }
  private ScreenOrientation() {}
}
