package com.zolaware.reblue;

import android.content.Context;
import android.graphics.*;
import android.graphics.drawable.Drawable;
import android.view.Gravity;
import android.widget.Button;

/** Static, focusable title-menu button; no continuous drawing or animation. */
final class AdventureButton extends Button {
  private static Bitmap labelAtlas;
  private static Rect[] labelBounds;
  private Rect labelSource;
  private final Paint labelPaint=new Paint(Paint.ANTI_ALIAS_FLAG|Paint.FILTER_BITMAP_FLAG);
  private final RectF labelTarget=new RectF();
  private static synchronized void loadLabels(Context c){
    if(labelAtlas!=null)return;
    BitmapFactory.Options options=new BitmapFactory.Options();options.inScaled=false;
    labelAtlas=BitmapFactory.decodeResource(c.getResources(),R.drawable.menu_labels,options);
    if(labelAtlas==null)return;
    int w=labelAtlas.getWidth(),h=labelAtlas.getHeight();int[] pixels=new int[w*h];labelAtlas.getPixels(pixels,0,w,0,0,w,h);
    // Boundaries lie in the transparent gaps between the four supplied labels.
    double[] split={0,367.0/1254,682.0/1254,964.0/1254,1};labelBounds=new Rect[4];
    for(int row=0;row<4;row++){int left=w,right=0,top=h,bottom=0;
      for(int y=(int)(split[row]*h);y<(int)(split[row+1]*h);y++)for(int x=0;x<w;x++)if((pixels[y*w+x]>>>24)>16){left=Math.min(left,x);right=Math.max(right,x+1);top=Math.min(top,y);bottom=Math.max(bottom,y+1);}
      labelBounds[row]=right>left?new Rect(Math.max(0,left-2),Math.max(0,top-2),Math.min(w,right+2),Math.min(h,bottom+2)):null;
    }
  }
  @Override protected void onDraw(Canvas canvas){
    super.onDraw(canvas);
    if(labelSource==null||labelAtlas==null)return;
    float scale=Math.min((getWidth()-PortUi.dp(getContext(),48))/(float)labelSource.width(),PortUi.dp(getContext(),32)/(float)labelSource.height());
    if(scale<=0)return;float width=labelSource.width()*scale,height=labelSource.height()*scale;
    labelTarget.set((getWidth()-width)/2,(getHeight()-height)/2,(getWidth()+width)/2,(getHeight()+height)/2);
    labelPaint.setAlpha(isEnabled()?255:130);canvas.drawBitmap(labelAtlas,labelSource,labelTarget,labelPaint);
  }

  AdventureButton(Context c,String text){
    super(c);setText(text);setAllCaps(false);setTextSize(23);setTypeface(Typeface.create("sans-serif-black",Typeface.BOLD));
    setTextColor(new android.content.res.ColorStateList(new int[][]{new int[]{android.R.attr.state_pressed},new int[]{android.R.attr.state_focused},new int[]{}},new int[]{0xFF10243B,0xFF10243B,0xFFFFF3D3}));setGravity(Gravity.CENTER);setPadding(PortUi.dp(c,20),0,PortUi.dp(c,20),0);
    int row=java.util.Arrays.asList("Play","Options","Game files","Quit").indexOf(text);
    if(row>=0){loadLabels(c);if(labelBounds!=null){labelSource=labelBounds[row];if(labelSource!=null)setTextColor(Color.TRANSPARENT);}}
    setMinHeight(PortUi.dp(c,52));setFocusable(true);setBackground(new MenuBackground(c));
    setOnFocusChangeListener((v,focus)->{
      boolean motion=PortSettings.prefs(c).getBoolean("animate_menu",true)&&android.provider.Settings.Global.getFloat(c.getContentResolver(),android.provider.Settings.Global.ANIMATOR_DURATION_SCALE,1f)>0;
      animate().cancel();if(motion)animate().scaleX(focus?1.025f:1f).scaleY(focus?1.025f:1f).setDuration(140).start();else{setScaleX(1f);setScaleY(1f);}
    });
  }
  private static final class MenuBackground extends Drawable {
    private final Paint paint=new Paint(3);private final Path path=new Path();private final float border;
    MenuBackground(Context c){border=PortUi.dp(c,2);}
    @Override public void draw(Canvas canvas){
      Rect r=getBounds();float w=r.width(),h=r.height();if(w==0||h==0)return;
      canvas.save();canvas.translate(r.left,r.top);boolean active=false;
      for(int state:getState())if(state==android.R.attr.state_focused||state==android.R.attr.state_pressed)active=true;
      path.reset();path.moveTo(7,5);path.lineTo(w*.38f,2);path.lineTo(w*.7f,4);path.lineTo(w-6,1);
      path.lineTo(w-1,h-9);path.lineTo(w-17,h-2);path.lineTo(w*.45f,h-4);path.lineTo(10,h-1);path.close();
      paint.setStyle(Paint.Style.FILL);paint.setShader(new LinearGradient(0,0,0,h,active?0xFFFFD777:0xFF216B99,active?0xFFEAA43E:0xFF103D66,Shader.TileMode.CLAMP));
      canvas.drawPath(path,paint);paint.setShader(null);paint.setStyle(Paint.Style.STROKE);paint.setStrokeWidth(border);paint.setColor(active?0xFFFFE9AC:0xFF458BB1);canvas.drawPath(path,paint);canvas.restore();
    }
    @Override public boolean isStateful(){return true;}
    @Override protected boolean onStateChange(int[] state){invalidateSelf();return true;}
    @Override public void setAlpha(int alpha){paint.setAlpha(alpha);}
    @Override public void setColorFilter(ColorFilter filter){paint.setColorFilter(filter);}
    @Override public int getOpacity(){return PixelFormat.TRANSLUCENT;}
  }
}
