package fr.looptok.app;

import android.app.Activity;
import android.content.Context;
import android.content.res.ColorStateList;
import android.graphics.Canvas;
import android.graphics.Color;
import android.graphics.Paint;
import android.graphics.Path;
import android.graphics.Typeface;
import android.graphics.drawable.Drawable;
import android.graphics.drawable.GradientDrawable;
import android.graphics.drawable.RippleDrawable;
import android.os.Build;
import android.text.TextUtils;
import android.util.SparseArray;
import android.view.Gravity;
import android.view.View;
import android.view.WindowInsets;
import android.widget.LinearLayout;
import android.widget.TextView;

final class Ui {
    static final int MATCH = -1, WRAP = -2, LINE = 0xffe6e2e4, CARD = 0xfff0edf1;
    final Context c;
    private final SparseArray<Typeface> fonts = new SparseArray<>();
    Ui(Context c) { this.c=c; }
    static void edgeToEdge(Activity activity, View root) {
        if (Build.VERSION.SDK_INT>=30) {
            activity.getWindow().setDecorFitsSystemWindows(false);
            activity.getWindow().getInsetsController().setSystemBarsAppearance(
                    android.view.WindowInsetsController.APPEARANCE_LIGHT_STATUS_BARS | android.view.WindowInsetsController.APPEARANCE_LIGHT_NAVIGATION_BARS,
                    android.view.WindowInsetsController.APPEARANCE_LIGHT_STATUS_BARS | android.view.WindowInsetsController.APPEARANCE_LIGHT_NAVIGATION_BARS);
        } else {
            activity.getWindow().getDecorView().setSystemUiVisibility(View.SYSTEM_UI_FLAG_LAYOUT_STABLE|View.SYSTEM_UI_FLAG_LAYOUT_FULLSCREEN|
                    View.SYSTEM_UI_FLAG_LAYOUT_HIDE_NAVIGATION|View.SYSTEM_UI_FLAG_LIGHT_STATUS_BAR|View.SYSTEM_UI_FLAG_LIGHT_NAVIGATION_BAR);
        }
        root.setOnApplyWindowInsetsListener((v,insets)->{
            if (Build.VERSION.SDK_INT>=30) {
                android.graphics.Insets a=insets.getInsets(WindowInsets.Type.systemBars()|WindowInsets.Type.displayCutout());
                v.setPadding(a.left,a.top,a.right,a.bottom);
            } else v.setPadding(insets.getSystemWindowInsetLeft(),insets.getSystemWindowInsetTop(),insets.getSystemWindowInsetRight(),insets.getSystemWindowInsetBottom());
            return insets;
        });
    }
    int dp(float v) { return Math.round(v*c.getResources().getDisplayMetrics().density); }
    int size(int v) { return v < 0 ? v : dp(v); }
    LinearLayout.LayoutParams lp(int w,int h) { return new LinearLayout.LayoutParams(size(w),size(h)); }
    LinearLayout column() { LinearLayout l=new LinearLayout(c); l.setOrientation(LinearLayout.VERTICAL); return l; }
    LinearLayout row() { LinearLayout l=new LinearLayout(c); l.setGravity(Gravity.CENTER_VERTICAL); return l; }
    void pad(View v,int l,int t,int r,int b) { v.setPadding(dp(l),dp(t),dp(r),dp(b)); }
    void gap(LinearLayout l,int n) { l.addView(new View(c),lp(l.getOrientation()==LinearLayout.HORIZONTAL ? n : 1,l.getOrientation()==LinearLayout.HORIZONTAL ? 1 : n)); }
    Typeface font(int weight) {
        Typeface f=fonts.get(weight);
        if(f==null) {
            f=new Typeface.Builder(c.getAssets(),"dm_sans.ttf").setFontVariationSettings("'wght' "+weight).build();
            if(f==null) f=Typeface.create(Typeface.DEFAULT,weight,false);
            fonts.put(weight,f);
        }
        return f;
    }
    TextView text(String value,int sp,int weight,int color) {
        TextView t=new TextView(c); t.setText(value); t.setTextSize(sp); t.setTypeface(font(weight));
        t.setTextColor(color); t.setIncludeFontPadding(false); return t;
    }
    void lines(TextView t,int max) { t.setMaxLines(max); t.setEllipsize(TextUtils.TruncateAt.END); }
    GradientDrawable shape(int color,int radius,int border) {
        GradientDrawable d=new GradientDrawable(); d.setColor(color); d.setCornerRadius(dp(radius));
        if(border!=0) d.setStroke(dp(1),border); return d;
    }
    Drawable touch(int color,int radius,int border) {
        int tint=color==Artwork.INK ? 0x28ffffff : 0x17000000;
        return new RippleDrawable(ColorStateList.valueOf(tint),shape(color,radius,border),shape(Color.WHITE,radius,0));
    }
    TextView button(String title,boolean strong,View.OnClickListener click) {
        TextView t=text(title,15,680,strong?Color.WHITE:Artwork.INK);
        t.setGravity(Gravity.CENTER); pad(t,22,10,22,10); t.setMinHeight(dp(50));
        t.setBackground(touch(strong?Artwork.INK:Artwork.PAPER,26,strong?0:LINE));
        t.setOnClickListener(click); t.setFocusable(true); return t;
    }
    Icon icon(String kind,int color,float glyphSize) { return new Icon(c,kind,color,dp(glyphSize)); }
    Icon action(String kind,String label,int color,int fill,int border,float glyphSize,View.OnClickListener cb) {
        Icon i=icon(kind,color,glyphSize);
        i.setBackground(touch(fill,100,border)); i.setContentDescription(label);
        i.setOnClickListener(cb); i.setFocusable(true); return i;
    }
    static final class Icon extends View {
        private final Paint p=new Paint(Paint.ANTI_ALIAS_FLAG);
        private final int color;
        private final float glyphSize;
        private String kind;
        Icon(Context c,String kind,int color,float glyphSize) {super(c);this.kind=kind;this.color=color;this.glyphSize=glyphSize;}
        void kind(String value) { if(!value.equals(kind)){kind=value;invalidate();} }
        @Override public CharSequence getAccessibilityClassName() { return isClickable() ? "android.widget.Button" : super.getAccessibilityClassName(); }
        @Override protected void onDraw(Canvas c) {
            c.save(); c.translate(getWidth()/2f,getHeight()/2f);
            if(kind.equals("loop")) {
                c.scale(glyphSize/57f,glyphSize/57f); Artwork.loop(c,p,color); c.restore(); return;
            }
            c.scale(glyphSize/24f,glyphSize/24f);
            p.setColor(color);p.setStyle(Paint.Style.STROKE);p.setStrokeWidth(1.9f);
            p.setStrokeCap(Paint.Cap.ROUND);p.setStrokeJoin(Paint.Join.ROUND);
            switch(kind) {
                case "add" -> {c.drawLine(-7,0,7,0,p); c.drawLine(0,-7,0,7,p);}
                case "back" -> {
                    c.drawLine(-8,0,8,0,p);
                    c.drawLine(-8,0,-1,-7,p);
                    c.drawLine(-8,0,-1,7,p);
                }
                case "undo", "redo" -> {
                    if (kind.equals("redo")) c.scale(-1,1);
                    Path arrow = new Path();
                    arrow.moveTo(-3,-8); arrow.lineTo(-8,-3); arrow.lineTo(-3,2);
                    arrow.moveTo(-8,-3); arrow.lineTo(3,-3);
                    arrow.cubicTo(10,-3,10,7,3,7); arrow.lineTo(-1,7);
                    c.drawPath(arrow,p);
                }
                case "trim" -> {
                    c.drawLine(-8,-8,-8,8,p); c.drawLine(8,-8,8,8,p);
                    c.drawLine(-4,-2,-4,2,p); c.drawLine(0,-5,0,5,p); c.drawLine(4,-3,4,3,p);
                }
                case "cut" -> {
                    c.drawCircle(-5.5f,-5.5f,3.2f,p); c.drawCircle(-5.5f,5.5f,3.2f,p);
                    c.drawLine(-3,-3,8,7,p); c.drawLine(-3,3,8,-7,p);
                }
                case "play" -> {
                    p.setStyle(Paint.Style.FILL); Path play=new Path();
                    play.moveTo(-5.4f,-8);play.quadTo(-6.3f,-8.6f,-6.3f,-6.8f);play.lineTo(-6.3f,6.8f);
                    play.quadTo(-6.3f,8.6f,-4.8f,7.7f);play.lineTo(7,1.2f);play.quadTo(9,0,7,-1.2f);play.close();c.drawPath(play,p);
                }
                case "pause" -> {
                    p.setStyle(Paint.Style.FILL);c.drawRoundRect(-6,-7.5f,-1.6f,7.5f,1.3f,1.3f,p);
                    c.drawRoundRect(1.6f,-7.5f,6,7.5f,1.3f,1.3f,p);
                }
                case "more" -> {
                    p.setStyle(Paint.Style.FILL);for(int x=-6;x<=6;x+=6)c.drawCircle(x,0,1.65f,p);
                }
                case "file" -> {
                    Path folder=new Path();folder.moveTo(-9,-5);folder.quadTo(-9,-7,-7,-7);folder.lineTo(-2,-7);
                    folder.lineTo(0,-4);folder.lineTo(7,-4);folder.quadTo(9,-4,9,-2);folder.lineTo(9,6);
                    folder.quadTo(9,8,7,8);folder.lineTo(-7,8);folder.quadTo(-9,8,-9,6);folder.close();c.drawPath(folder,p);
                }
                case "right" -> {Path a=new Path();a.moveTo(-2,-4);a.lineTo(2,0);a.lineTo(-2,4);c.drawPath(a,p);}
            }
            c.restore();
        }
    }
}
