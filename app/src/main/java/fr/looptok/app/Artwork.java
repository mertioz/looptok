package fr.looptok.app;

import android.content.Context;
import android.graphics.Bitmap;
import android.graphics.Canvas;
import android.graphics.Color;
import android.graphics.LinearGradient;
import android.graphics.Paint;
import android.graphics.Path;
import android.graphics.RectF;
import android.graphics.Shader;
import android.graphics.SweepGradient;
import android.os.SystemClock;
import android.view.View;

import java.io.ByteArrayOutputStream;

final class Artwork extends View {
    static final int PAPER = 0xfffaf9f6, INK = 0xff241f29, MUTED = 0xff68636b, LILAC = 0xffd5b9f4;
    private static final int[][] PALETTES = {
            {0xffe6d4f5,0xffbb95dc,0xff6d4587}, {0xffefcfbd,0xffdcab97,0xff885543},
            {0xffcfddd3,0xffa4c4ae,0xff486454}, {0xffcedbf0,0xffa5bde3,0xff4c638a}
    };
    private final Paint p = new Paint(Paint.ANTI_ALIAS_FLAG | Paint.DITHER_FLAG);
    private static final SweepGradient VINYL = new SweepGradient(0,0,
            new int[]{0xff25222b,0xff1a171e,0xff4b4650,0xff25222a,0xff17151b,0xff3d3943,0xff25222b},
            new float[]{0f,.16f,.31f,.43f,.65f,.82f,1f});
    private final int[] palette;
    private final boolean small;
    private long started;
    private float rotation;

    Artwork(Context c, String key, boolean small) {
        super(c);
        this.small = small;
        palette = PALETTES[key == null ? 0 : Math.floorMod(key.hashCode(), PALETTES.length)];
        setImportantForAccessibility(IMPORTANT_FOR_ACCESSIBILITY_NO);
    }

    void playing(boolean playing) {
        if (playing && started == 0) started = SystemClock.uptimeMillis();
        if (!playing && started != 0) { rotation = angle(); started = 0; }
        invalidate();
    }
    private float angle() {
        return (rotation + (started == 0 ? 0 : (SystemClock.uptimeMillis()-started)*.017f)) % 360;
    }
    @Override protected void onDraw(Canvas c) {
        super.onDraw(c);
        c.save();
        if (small) {
            float s = Math.min(getWidth(), getHeight()) / 92f;
            c.translate(getWidth()/2f, getHeight()/2f);
            c.scale(s,s);
            p.setStyle(Paint.Style.FILL); p.setColor(palette[0]);
            c.drawRoundRect(-46,-46,46,46,17,17,p);
            c.scale(.44f,.44f);
            drawDisc(c, false);
        } else {
            float s = Math.min(getWidth()/326f, getHeight()/208f);
            c.translate((getWidth()-326*s)/2f,(getHeight()-208*s)/2f);
            c.scale(s,s);
            c.save();
            c.translate(209,103);
            drawDisc(c,true);
            c.restore();
            drawSleeve(c);
        }
        c.restore();
        if (started != 0 && isShown()) postInvalidateDelayed(50);
    }
    private void drawDisc(Canvas c, boolean large) {
        c.save();
        c.rotate(angle());
        p.setStyle(Paint.Style.FILL); p.setColor(Color.BLACK);
        c.drawCircle(0,1.3f,79,p);
        p.setColor(Color.WHITE); p.setShader(VINYL);
        c.drawCircle(0,0,78.5f,p); p.setShader(null);
        p.setStyle(Paint.Style.STROKE);
        for (int i=0; i<(large ? 30 : 14); i++) {
            float rad = 76.8f - i*(large ? 1.53f : 3.2f);
            p.setStrokeWidth(i%5==1 ? .75f : .45f); p.setColor(i%4==0 ? 0x55050008 : 0x36ffffff);
            c.drawCircle(0,0,rad,p);
        }
        p.setStyle(Paint.Style.FILL);
        p.setColor(palette[1]); c.drawCircle(0,0,26.8f,p);
        p.setColor(palette[0]); c.drawArc(-26.8f,-26.8f,26.8f,26.8f,110,180,true,p);
        p.setColor(0xff19171c); c.drawCircle(0,0,3.8f,p);
        p.setStyle(Paint.Style.STROKE); p.setColor(0x39735884); p.setStrokeWidth(.8f);
        c.drawCircle(0,0,18f,p);
        p.setStyle(Paint.Style.FILL); c.restore();
    }
    private void drawSleeve(Canvas c) {
        c.save();
        c.rotate(-9,123,105);
        RectF frame = new RectF(40,25,201,186);
        p.setStyle(Paint.Style.FILL);
        for(int i=6;i>0;i--) {
            p.setColor(0x060f0c12);
            c.drawRoundRect(frame.left-i*.7f,frame.top+i*.3f,frame.right+i*.8f,frame.bottom+i*.9f,2,2,p);
        }
        p.setColor(Color.WHITE);
        p.setShader(new LinearGradient(40,25,201,186,new int[]{palette[0],palette[1],palette[0]},new float[]{0f,.67f,1f},Shader.TileMode.CLAMP));
        c.drawRoundRect(frame,1.8f,1.8f,p); p.setShader(null);
        c.save(); c.clipRect(frame);
        // The printed lines stay fixed on the sleeve while the record turns independently.
        p.setStyle(Paint.Style.STROKE); p.setStrokeWidth(.95f); p.setColor(palette[2]); p.setAlpha(170);
        c.save(); c.rotate(-33,121,108);
        for(int i=0;i<20;i++) {
            float spread = i*3.35f;
            c.drawOval(76-spread,91-spread*.78f,167+spread,125+spread*.78f,p);
        }
        c.restore();
        p.setStyle(Paint.Style.FILL); p.setColor(INK);
        c.drawRoundRect(104,96,138,117,10.5f,10.5f,p);
        c.save(); c.translate(121,106.5f); c.scale(.44f,.44f); loop(c,p,palette[0]); c.restore();
        c.restore();
        p.setStyle(Paint.Style.STROKE); p.setStrokeWidth(.8f); p.setColor(0x33ffffff);
        c.drawRoundRect(frame,1.8f,1.8f,p); p.setStyle(Paint.Style.FILL); c.restore();
    }
    static void loop(Canvas c, Paint p, int color) {
        Path path=new Path();
        path.moveTo(0,0); path.cubicTo(-6,-8,-10,-11,-15,-11);
        path.cubicTo(-22,-11,-26,-6,-26,0); path.cubicTo(-26,6,-22,11,-15,11);
        path.cubicTo(-9,11,-5,6,0,0); path.cubicTo(6,-7,10,-11,15,-11);
        path.cubicTo(22,-11,26,-6,26,0); path.cubicTo(26,6,22,11,15,11);
        path.cubicTo(11,11,8,9,5,6);
        p.setColor(color); p.setStyle(Paint.Style.STROKE); p.setStrokeWidth(6.5f);
        p.setStrokeCap(Paint.Cap.ROUND); p.setStrokeJoin(Paint.Join.ROUND);
        c.drawPath(path,p); p.setStyle(Paint.Style.FILL);
    }
    static byte[] cover(Context context, String key) {
        Artwork art = new Artwork(context,key,false);
        Bitmap bm = Bitmap.createBitmap(320,320,Bitmap.Config.ARGB_8888);
        Canvas c = new Canvas(bm); c.drawColor(PAPER);
        art.layout(0,0,320,320); art.draw(c);
        ByteArrayOutputStream out = new ByteArrayOutputStream();
        bm.compress(Bitmap.CompressFormat.PNG,100,out); bm.recycle();
        return out.toByteArray();
    }
}
