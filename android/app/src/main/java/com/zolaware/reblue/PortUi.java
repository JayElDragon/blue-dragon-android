package com.zolaware.reblue;

import android.content.Context;
import android.content.res.ColorStateList;
import android.graphics.Typeface;
import android.graphics.drawable.GradientDrawable;
import android.graphics.drawable.StateListDrawable;
import android.view.View;
import android.widget.Button;
import android.widget.LinearLayout;
import android.widget.TextView;

/** Shared styling for the Android launcher and in-game quick settings. */
final class PortUi {
  static final int BACKGROUND=0xFF091321, SURFACE=0xFF132238, TEXT=0xFFEDF5FF;
  static final int MUTED=0xFF9EB0C8, ACCENT=0xFF71E2CF, BORDER=0xFF2A415B;
  static int dp(Context c,int value){return Math.round(value*c.getResources().getDisplayMetrics().density);}
  static GradientDrawable background(Context c,int color,int radius){
    GradientDrawable d=new GradientDrawable();d.setColor(color);d.setCornerRadius(dp(c,radius));return d;
  }
  static TextView text(Context c,String value,int size,int color){
    TextView t=new TextView(c);t.setText(value);t.setTextSize(size);t.setTextColor(color);
    t.setFontFeatureSettings("kern");t.setLineSpacing(dp(c,3),1f);return t;
  }
  static View xboxHints(Context c){
    LinearLayout row=new LinearLayout(c);row.setGravity(android.view.Gravity.CENTER_VERTICAL);row.setContentDescription("Xbox A: Select. Xbox B: Back.");
    String[] keys={"A","B"},labels={"Select","Back"};int[] colors={0xFF168A39,0xFFC43B36};
    for(int i=0;i<2;i++){
      TextView key=text(c,keys[i],16,0xFFFFFFFF);key.setTypeface(null,Typeface.BOLD);key.setGravity(android.view.Gravity.CENTER);key.setIncludeFontPadding(false);
      GradientDrawable circle=new GradientDrawable(GradientDrawable.Orientation.TL_BR,new int[]{colors[i],i==0?0xFF096126:0xFF8C2224});circle.setShape(GradientDrawable.OVAL);circle.setStroke(dp(c,1),0x88FFFFFF);key.setBackground(circle);
      LinearLayout.LayoutParams kp=new LinearLayout.LayoutParams(dp(c,30),dp(c,30));kp.leftMargin=dp(c,i==0?0:16);row.addView(key,kp);
      TextView label=text(c,labels[i],14,0xFFFFEAC3);label.setPadding(dp(c,7),0,0,0);row.addView(label);
    }return row;
  }
  static LinearLayout column(Context c){
    LinearLayout l=new LinearLayout(c);l.setOrientation(LinearLayout.VERTICAL);return l;
  }
  static LinearLayout card(Context c){
    LinearLayout l=column(c);int p=dp(c,20);l.setPadding(p,p,p,p);
    GradientDrawable d=background(c,SURFACE,22);d.setStroke(dp(c,1),BORDER);l.setBackground(d);
    LinearLayout.LayoutParams lp=new LinearLayout.LayoutParams(-1,-2);lp.bottomMargin=dp(c,16);l.setLayoutParams(lp);return l;
  }
  static void heading(LinearLayout parent,String value,String description){
    Context c=parent.getContext();TextView h=text(c,value,20,TEXT);h.setTypeface(null,Typeface.BOLD);parent.addView(h);
    if(description!=null){TextView s=text(c,description,14,MUTED);s.setPadding(0,dp(c,6),0,dp(c,12));parent.addView(s);}
  }
  static Button button(Context c,String value,boolean primary){
    Button b=new Button(c);b.setText(value);b.setAllCaps(false);b.setTextSize(16);b.setTypeface(null,Typeface.BOLD);
    b.setTextColor(primary?BACKGROUND:TEXT);b.setMinHeight(dp(c,52));b.setPadding(dp(c,16),dp(c,8),dp(c,16),dp(c,8));
    StateListDrawable states=new StateListDrawable();
    GradientDrawable focused=background(c,primary?0xFFB6FFF0:0xFF284962,14);focused.setStroke(dp(c,2),ACCENT);
    states.addState(new int[]{android.R.attr.state_pressed},focused);
    states.addState(new int[]{android.R.attr.state_focused},focused);
    states.addState(new int[]{},background(c,primary?ACCENT:0xFF20354D,14));b.setBackground(states);
    b.setFocusable(true);return b;
  }
}
