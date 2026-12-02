package fr.looptok.app;

import android.app.Activity;
import android.app.AlertDialog;
import android.app.Dialog;
import android.content.ClipData;
import android.content.ClipboardManager;
import android.content.ComponentName;
import android.content.Intent;
import android.content.res.ColorStateList;
import android.graphics.Color;
import android.graphics.Typeface;
import android.graphics.drawable.ColorDrawable;
import android.graphics.drawable.GradientDrawable;
import android.net.Uri;
import android.os.Build;
import android.os.Bundle;
import android.os.Handler;
import android.os.Looper;
import android.text.InputType;
import android.view.Gravity;
import android.view.View;
import android.view.Window;
import android.view.WindowInsets;
import android.view.WindowManager;
import android.widget.EditText;
import android.widget.FrameLayout;
import android.widget.LinearLayout;
import android.widget.PopupMenu;
import android.widget.ProgressBar;
import android.widget.ScrollView;
import android.widget.SeekBar;
import android.widget.TextView;
import android.widget.Toast;

import androidx.media3.common.MediaItem;
import androidx.media3.common.PlaybackException;
import androidx.media3.common.Player;
import androidx.media3.session.MediaController;
import androidx.media3.session.SessionToken;
import com.google.common.util.concurrent.ListenableFuture;

import java.io.FileInputStream;
import java.io.OutputStream;
import java.util.List;
import java.util.Locale;

import static fr.looptok.app.Artwork.*;
import static fr.looptok.app.Ui.*;

public final class MainActivity extends Activity implements Imports.Listener {
    private static final int PICK_FILE=11, EXPORT_FILE=12;
    private final Handler timer = new Handler(Looper.getMainLooper());
    private final Runnable tick = new Runnable() {
        @Override public void run() {
            position();
            if(started && player!=null && player.isPlaying()) timer.postDelayed(this,350);
        }
    };
    private Ui ui;
    private Library library;
    private Imports imports;
    private MediaController player;
    private ListenableFuture<MediaController> connection;
    private LinearLayout root, body, progress, header;
    private TextView stageLabel, elapsed, total;
    private ScrollView scroll;
    private SeekBar seek;
    private Ui.Icon transport;
    private Artwork artwork;
    private boolean dragging, started;
    private String selected, exportId, pendingPlay;
    private List<Library.Track> tracks = List.of();
    private final Player.Listener listener = new Player.Listener() {
        @Override public void onEvents(Player p,Player.Events events) {
            if (events.contains(Player.EVENT_MEDIA_ITEM_TRANSITION)) followPlayer();
            playback();
        }
        @Override public void onPlayerError(PlaybackException error) {
            if (started) message("Impossible de lire ce fichier audio.");
        }
    };

    @Override public void onCreate(Bundle state) {
        super.onCreate(state);
        setVolumeControlStream(android.media.AudioManager.STREAM_MUSIC);
        ui = new Ui(this); library = Library.get(this); imports = Imports.get(this);
        selected = getPreferences(MODE_PRIVATE).getString("selected",null);
        if (state!=null) exportId=state.getString("export");
        root=ui.column(); root.setBackgroundColor(PAPER);
        setContentView(root);
        if (Build.VERSION.SDK_INT>=30) {
            getWindow().setDecorFitsSystemWindows(false);
            getWindow().getInsetsController().setSystemBarsAppearance(
                    android.view.WindowInsetsController.APPEARANCE_LIGHT_STATUS_BARS | android.view.WindowInsetsController.APPEARANCE_LIGHT_NAVIGATION_BARS,
                    android.view.WindowInsetsController.APPEARANCE_LIGHT_STATUS_BARS | android.view.WindowInsetsController.APPEARANCE_LIGHT_NAVIGATION_BARS);
        } else {
            getWindow().getDecorView().setSystemUiVisibility(View.SYSTEM_UI_FLAG_LAYOUT_STABLE|View.SYSTEM_UI_FLAG_LAYOUT_FULLSCREEN|
                    View.SYSTEM_UI_FLAG_LAYOUT_HIDE_NAVIGATION|View.SYSTEM_UI_FLAG_LIGHT_STATUS_BAR|View.SYSTEM_UI_FLAG_LIGHT_NAVIGATION_BAR);
        }
        root.setOnApplyWindowInsetsListener((v,insets)->{
            if (Build.VERSION.SDK_INT>=30) {
                android.graphics.Insets a=insets.getInsets(WindowInsets.Type.systemBars()|WindowInsets.Type.displayCutout());
                v.setPadding(a.left,a.top,a.right,a.bottom);
            } else v.setPadding(insets.getSystemWindowInsetLeft(),insets.getSystemWindowInsetTop(),insets.getSystemWindowInsetRight(),insets.getSystemWindowInsetBottom());
            return insets;
        });
        header=ui.row(); ui.pad(header,24,0,20,0);root.addView(header,ui.lp(MATCH,72));
        progress=ui.row(); ui.pad(progress,24,0,24,10); progress.setGravity(Gravity.CENTER_VERTICAL);
        ProgressBar spinner=new ProgressBar(this,null,android.R.attr.progressBarStyleSmall);
        spinner.setIndeterminateTintList(ColorStateList.valueOf(0xff80599d));
        progress.addView(spinner,ui.lp(18,18));ui.gap(progress,10);
        stageLabel=ui.text("",13,600,MUTED);stageLabel.setAccessibilityLiveRegion(View.ACCESSIBILITY_LIVE_REGION_POLITE);
        progress.addView(stageLabel);progress.setVisibility(View.GONE);root.addView(progress,ui.lp(MATCH,WRAP));
        scroll=new ScrollView(this);scroll.setFillViewport(true);scroll.setVerticalScrollBarEnabled(false);
        root.addView(scroll,new LinearLayout.LayoutParams(MATCH,0,1));
        FrameLayout center=new FrameLayout(this);scroll.addView(center);
        body=ui.column();
        int width=Math.min(getResources().getDisplayMetrics().widthPixels,ui.dp(560));
        center.addView(body,new FrameLayout.LayoutParams(width,MATCH,Gravity.TOP|Gravity.CENTER_HORIZONTAL));
        refresh();
        if(state==null) receive(getIntent());
    }

    @Override protected void onNewIntent(Intent intent) {
        super.onNewIntent(intent); setIntent(intent); receive(intent);
    }
    private void receive(Intent intent) {
        if(intent==null || !Intent.ACTION_SEND.equals(intent.getAction())) return;
        Uri file=intent.getParcelableExtra(Intent.EXTRA_STREAM);
        CharSequence raw=intent.getCharSequenceExtra(Intent.EXTRA_TEXT);
        ClipData clip=intent.getClipData();
        if(clip!=null) for(int i=0;i<clip.getItemCount();i++) {
            ClipData.Item item=clip.getItemAt(i);
            if(file==null && item.getUri()!=null && "content".equals(item.getUri().getScheme())) file=item.getUri();
            if(raw==null && item.getText()!=null) raw=item.getText();
            if(raw==null && item.getUri()!=null && "https".equals(item.getUri().getScheme())) raw=item.getUri().toString();
        }
        setIntent(new Intent(this,MainActivity.class).setAction(Intent.ACTION_MAIN));
        imports.add(file,raw==null ? null : raw.toString());
    }
    @Override protected void onStart() {
        super.onStart(); started=true;
        imports.attach(this);
        ListenableFuture<MediaController> next=new MediaController.Builder(this,new SessionToken(this,new ComponentName(this,PlaybackService.class))).buildAsync();
        connection=next;
        next.addListener(()->{
            if(connection!=next || !started) return;
            try {
                player=next.get();player.addListener(listener);
                if(pendingPlay!=null) {
                    Library.Track track=library.byId(pendingPlay);pendingPlay=null;
                    if(track!=null) play(track);
                } else followPlayer();
                playback();
            } catch(Exception e) { message("Le lecteur n’a pas pu démarrer."); }
        },getMainExecutor());
    }
    @Override protected void onStop() {
        started=false;timer.removeCallbacks(tick); imports.detach(this);
        if(artwork!=null) artwork.playing(false);
        if(player!=null) player.removeListener(listener);
        if(connection!=null) MediaController.releaseFuture(connection);
        player=null;connection=null;super.onStop();
    }
    @Override protected void onSaveInstanceState(Bundle out) {
        super.onSaveInstanceState(out);out.putString("export",exportId);
    }
    private void followPlayer() {
        if(player==null || player.getCurrentMediaItem()==null) return;
        String id=player.getCurrentMediaItem().mediaId;
        if(!id.equals(selected) && library.byId(id)!=null) {select(id);refresh();}
    }
    private void select(String id) { selected=id;getPreferences(MODE_PRIVATE).edit().putString("selected",id).apply(); }
    private Library.Track current() {
        for(Library.Track t:tracks) if(t.id().equals(selected)) return t;
        return null;
    }
    private boolean loaded(String id) {
        MediaItem m=player==null?null:player.getCurrentMediaItem();
        return m!=null && m.mediaId.equals(id);
    }
    private void refresh() {
        tracks=library.all();
        if(current()==null) select(tracks.isEmpty()?null:tracks.get(0).id());
        header.removeAllViews();
        Ui.Icon brand=ui.icon("loop",INK,35);brand.setContentDescription("LoopTok");header.addView(brand,ui.lp(37,44));
        header.addView(new View(this),new LinearLayout.LayoutParams(0,1,1));
        if(!tracks.isEmpty()) header.addView(ui.action("add","Ajouter un son",INK,PAPER,LINE,22,v->addSheet()),ui.lp(48,48));
        body.removeAllViews(); seek=null;transport=null;artwork=null;dragging=false;
        ui.pad(body,24,tracks.isEmpty()?0:8,24,tracks.isEmpty()?52:28);
        if(tracks.isEmpty()) empty(); else collection(current());
        playback();
    }
    private void empty() {
        body.setGravity(Gravity.CENTER);
        artwork=new Artwork(this,null,false);body.addView(artwork,ui.lp(MATCH,212));
        ui.gap(body,26);
        TextView heading=ui.text("Ta première boucle",33,740,INK);heading.setLetterSpacing(-.05f);
        heading.setGravity(Gravity.CENTER);body.addView(heading,ui.lp(MATCH,WRAP));
        ui.gap(body,10);
        TextView hint=ui.text("Dans TikTok, touche Partager puis choisis LoopTok pour garder le son.",16,450,MUTED);
        hint.setGravity(Gravity.CENTER);hint.setMaxWidth(ui.dp(300));hint.setLineSpacing(ui.dp(2),1);
        body.addView(hint,ui.lp(WRAP,WRAP));
        ui.gap(body,26);
        LinearLayout add=ui.row();add.setGravity(Gravity.CENTER);ui.pad(add,21,0,23,0);
        add.setBackground(ui.touch(INK,28,0));add.setOnClickListener(v->addSheet());add.setFocusable(true);
        add.setContentDescription("Ajouter un son");
        add.addView(ui.icon("add",Color.WHITE,19),ui.lp(19,24));ui.gap(add,9);
        add.addView(ui.text("Ajouter un son",15,650,Color.WHITE));body.addView(add,ui.lp(WRAP,52));
    }
    private void collection(Library.Track track) {
        body.setGravity(Gravity.TOP);
        LinearLayout card=ui.column();card.setBackground(ui.shape(CARD,28,0));ui.pad(card,20,17,20,16);
        body.addView(card,ui.lp(MATCH,WRAP));
        LinearLayout loop=ui.row();loop.addView(ui.icon("loop",0xff6a547c,22),ui.lp(23,21));ui.gap(loop,6);
        loop.addView(ui.text("En boucle",13,650,0xff695573));card.addView(loop);
        artwork=new Artwork(this,track.id(),false);card.addView(artwork,ui.lp(MATCH,165));
        ui.gap(card,8);
        LinearLayout info=ui.row();card.addView(info,ui.lp(MATCH,WRAP));
        LinearLayout labels=ui.column();info.addView(labels,new LinearLayout.LayoutParams(0,WRAP,1));
        TextView title=ui.text(track.title(),24,730,INK);title.setLetterSpacing(-.04f);ui.lines(title,2);labels.addView(title);
        if(!track.artist().isEmpty()) {ui.gap(labels,4);TextView artist=ui.text(track.artist(),14,500,MUTED);ui.lines(artist,1);labels.addView(artist);}
        ui.gap(info,12);
        transport=ui.action("play","Lire en boucle",Color.WHITE,INK,0,24,v->toggle(track));info.addView(transport,ui.lp(55,55));
        ui.gap(card,6);
        seek=new SeekBar(this);seek.setMax(1000);seek.setContentDescription("Position de lecture");
        ui.pad(seek,0,0,0,0);
        seek.setProgressTintList(ColorStateList.valueOf(0xff6e547e));
        seek.setProgressBackgroundTintList(ColorStateList.valueOf(0xffd5cfd8));
        GradientDrawable dot=ui.shape(0xff6e547e,10,0);dot.setSize(ui.dp(10),ui.dp(10));seek.setThumb(dot);seek.setThumbOffset(0);
        seek.setOnSeekBarChangeListener(new SeekBar.OnSeekBarChangeListener() {
            public void onStartTrackingTouch(SeekBar s){dragging=true;}
            public void onProgressChanged(SeekBar s,int value,boolean user){
                if(user) {long pos=duration(track)*value/1000;elapsed.setText(time(pos));
                    if(!dragging && loaded(track.id())) player.seekTo(pos);}
            }
            public void onStopTrackingTouch(SeekBar s){
                dragging=false;
                if(player!=null) {if(!loaded(track.id())) prepare(track);player.seekTo(duration(track)*s.getProgress()/1000);}
            }
        });
        card.addView(seek,ui.lp(MATCH,32));
        LinearLayout times=ui.row();card.addView(times,ui.lp(MATCH,WRAP));
        elapsed=clockText("0:00");total=clockText(time(track.duration()));times.addView(elapsed,new LinearLayout.LayoutParams(0,WRAP,1));times.addView(total);
        ui.gap(body,29);
        LinearLayout section=ui.row();body.addView(section,ui.lp(MATCH,WRAP));
        TextView label=ui.text("Mes sons",24,730,INK);label.setLetterSpacing(-.05f);
        section.addView(label,new LinearLayout.LayoutParams(0,WRAP,1));
        TextView count=ui.text(String.valueOf(tracks.size()),14,650,MUTED);section.addView(count);
        ui.gap(body,9);
        for(Library.Track item:tracks) row(item);
    }
    private TextView clockText(String value) {
        TextView t=ui.text(value,11,500,MUTED);t.setTypeface(Typeface.MONOSPACE);return t;
    }
    private void row(Library.Track t) {
        LinearLayout r=ui.row();ui.pad(r,0,6,0,6);r.setMinimumHeight(ui.dp(72));
        r.setBackground(ui.touch(PAPER,12,0));r.setOnClickListener(v->toggle(t));r.setFocusable(true);
        r.addView(new Artwork(this,t.id(),true),ui.lp(47,47));ui.gap(r,13);
        LinearLayout text=ui.column();r.addView(text,new LinearLayout.LayoutParams(0,WRAP,1));
        TextView title=ui.text(t.title(),16,660,INK);title.setLetterSpacing(-.018f);ui.lines(title,1);text.addView(title);
        ui.gap(text,4);String detail=t.artist().isEmpty()?time(t.duration()):t.artist()+"  ·  "+time(t.duration());
        TextView sub=ui.text(detail,13,450,MUTED);ui.lines(sub,1);text.addView(sub);
        Ui.Icon menu=ui.action("more","Options de "+t.title(),MUTED,Color.TRANSPARENT,0,22,v->actions(v,t));r.addView(menu,ui.lp(48,48));
        body.addView(r,ui.lp(MATCH,WRAP));
    }
    private void prepare(Library.Track t) { player.setMediaItem(t.mediaItem(library));player.prepare(); }
    private void play(Library.Track t) {
        if(player==null) {pendingPlay=t.id();return;}
        if(!t.id().equals(selected)) {select(t.id());refresh();}
        if(!loaded(t.id())) prepare(t);
        else if(player.getPlaybackState()==Player.STATE_IDLE) player.prepare();
        player.play();
        playback();
    }
    private void toggle(Library.Track t) {
        if(loaded(t.id()) && player.getPlayWhenReady()) player.pause();else play(t);
    }
    private long duration(Library.Track t) {
        return loaded(t.id()) && player.getDuration()>0?player.getDuration():Math.max(0,t.duration());
    }
    private void playback() {
        if(transport==null || selected==null) return;
        boolean playing=loaded(selected) && player.getPlayWhenReady();
        transport.kind(playing?"pause":"play");transport.setContentDescription(playing?"Mettre en pause":"Lire en boucle");
        if(artwork!=null) artwork.playing(playing && started && player.isPlaying());
        position();
        timer.removeCallbacks(tick);
        if(playing && started && player.isPlaying()) timer.postDelayed(tick,350);
    }
    private void position() {
        Library.Track t=current();
        if(seek==null || dragging || t==null) return;
        long length=duration(t), pos=loaded(t.id())?Math.max(0,player.getCurrentPosition()):0;
        int value=length<=0?0:(int)Math.min(1000,pos*1000/length);
        if(seek.getProgress()!=value) seek.setProgress(value);
        String elapsedText=time(pos), totalText=time(length);
        if(!android.text.TextUtils.equals(elapsed.getText(),elapsedText)) elapsed.setText(elapsedText);
        if(!android.text.TextUtils.equals(total.getText(),totalText)) total.setText(totalText);
    }
    private static String time(long millis) {
        long s=Math.max(0,millis)/1000;
        return s<3600 ? String.format(Locale.ROOT,"%d:%02d",s/60,s%60)
                : String.format(Locale.ROOT,"%d:%02d:%02d",s/3600,s/60%60,s%60);
    }
    @Override public void onImportProgress(String stage) {
        progress.setVisibility(stage==null?View.GONE:View.VISIBLE);
        if(stage!=null) stageLabel.setText(stage);
    }
    @Override public void onImportResult(Library.Track track,String failure) {
        if(track==null) {
            new AlertDialog.Builder(this).setTitle("Importation impossible").setMessage(failure)
                    .setPositiveButton("Fermer",null).setNeutralButton("Choisir un fichier",(d,w)->pick()).show();
        } else {
            if (loaded(track.id())) {
                for (Library.Track old : tracks) {
                    if (track.id().equals(old.id()) && !track.fileHash().equals(old.fileHash())) {
                        player.replaceMediaItem(0, track.mediaItem(library));
                        break;
                    }
                }
            }
            if(player==null || !player.getPlayWhenReady()) {
                if(player!=null && player.getCurrentMediaItem()!=null && !loaded(track.id())) player.clearMediaItems();
                select(track.id());
            }
            refresh();message("Son enregistré");
        }
    }
    private void addSheet() {
        Dialog dialog=new Dialog(this);
        LinearLayout panel=ui.column();ui.pad(panel,22,12,22,22);panel.setGravity(Gravity.CENTER_HORIZONTAL);
        panel.setBackground(ui.shape(PAPER,26,0));panel.setFocusableInTouchMode(true);
        View handle=new View(this);handle.setBackground(ui.shape(0xffd4cfd4,3,0));panel.addView(handle,ui.lp(34,4));
        ui.gap(panel,22);
        TextView title=ui.text("Ajouter un son",25,730,INK);title.setLetterSpacing(-.045f);panel.addView(title,ui.lp(MATCH,WRAP));
        ui.gap(panel,18);
        LinearLayout field=ui.row();field.setBackground(ui.shape(Color.WHITE,15,LINE));ui.pad(field,14,0,5,0);
        EditText url=new EditText(this);url.setSingleLine();url.setTextColor(INK);url.setHintTextColor(MUTED);
        url.setTextSize(15);url.setTypeface(ui.font(450));url.setHint("Lien TikTok");url.setBackgroundColor(Color.TRANSPARENT);ui.pad(url,0,0,0,0);
        url.setInputType(InputType.TYPE_CLASS_TEXT|InputType.TYPE_TEXT_VARIATION_URI);url.setImeOptions(android.view.inputmethod.EditorInfo.IME_ACTION_DONE);
        field.addView(url,new LinearLayout.LayoutParams(0,ui.dp(52),1));
        TextView paste=ui.text("Coller",14,650,0xff70518a);paste.setGravity(Gravity.CENTER);ui.pad(paste,12,0,12,0);
        paste.setBackground(ui.touch(Color.TRANSPARENT,12,0));paste.setFocusable(true);
        paste.setOnClickListener(v->{
            ClipboardManager cb=getSystemService(ClipboardManager.class);ClipData data=cb.getPrimaryClip();
            if(data!=null && data.getItemCount()>0) {CharSequence s=data.getItemAt(0).coerceToText(this);url.setText(s);url.setSelection(url.length());}
            else message("Le presse-papiers est vide.");
        });
        field.addView(paste,ui.lp(WRAP,48));panel.addView(field,ui.lp(MATCH,54));ui.gap(panel,10);
        TextView save=ui.button("Enregistrer le son",true,v->{
            String s=url.getText().toString();
            try{TikTok.find(s);}catch(Exception e){url.setError("Saisis un lien TikTok.");return;}
            dialog.dismiss();imports.add(null,s);
        });panel.addView(save,ui.lp(MATCH,50));
        url.setOnEditorActionListener((v,id,e)->{save.performClick();return true;});
        ui.gap(panel,14);
        LinearLayout file=ui.row();file.setBackground(ui.touch(PAPER,12,0));file.setOnClickListener(v->{dialog.dismiss();pick();});file.setFocusable(true);
        ui.pad(file,2,0,0,0);file.addView(ui.icon("file",INK,22),ui.lp(28,32));ui.gap(file,10);
        file.addView(ui.text("Importer un fichier audio ou vidéo",14,600,INK),new LinearLayout.LayoutParams(0,WRAP,1));
        file.addView(ui.icon("right",MUTED,22),ui.lp(24,36));panel.addView(file,ui.lp(MATCH,52));
        dialog.setContentView(panel);Window w=dialog.getWindow();w.setBackgroundDrawable(new ColorDrawable(Color.TRANSPARENT));w.setGravity(Gravity.BOTTOM);
        w.setLayout(Math.min(getResources().getDisplayMetrics().widthPixels,ui.dp(560)),WindowManager.LayoutParams.WRAP_CONTENT);
        w.setSoftInputMode(WindowManager.LayoutParams.SOFT_INPUT_ADJUST_RESIZE|WindowManager.LayoutParams.SOFT_INPUT_STATE_ALWAYS_HIDDEN);
        panel.setOnApplyWindowInsetsListener((v,insets)->{
            int bottom=Build.VERSION.SDK_INT>=30?insets.getInsets(WindowInsets.Type.navigationBars()).bottom:insets.getSystemWindowInsetBottom();
            v.setPadding(ui.dp(22),ui.dp(12),ui.dp(22),ui.dp(18)+bottom);return insets;
        });
        dialog.show();
    }
    private void pick() {
        startActivityForResult(new Intent(Intent.ACTION_OPEN_DOCUMENT).setType("*/*").addCategory(Intent.CATEGORY_OPENABLE)
                .putExtra(Intent.EXTRA_MIME_TYPES,new String[]{"audio/*","video/*"}),PICK_FILE);
    }
    private void actions(View anchor,Library.Track t) {
        PopupMenu menu=new PopupMenu(this,anchor);
        menu.getMenu().add(0,1,0,"Renommer");menu.getMenu().add(0,2,1,"Exporter l’audio");menu.getMenu().add(0,3,2,"Supprimer");
        menu.getMenu().add(0,4,0,"Volume de lecture");
        menu.setOnMenuItemClickListener(item->{
            switch(item.getItemId()) {
                case 4 -> new AlertDialog.Builder(this).setTitle("Volume de lecture")
                        .setSingleChoiceItems(new String[]{"D’origine","Standard","Renforcé (+4 dB)"},
                                PlaybackLevels.mode(this,t.id()),(dialog,choice)->{
                                    PlaybackLevels.setMode(this,t.id(),choice);
                                    dialog.dismiss();
                                }).setNegativeButton("Annuler",null).show();
                case 1 -> rename(t);
                case 2 -> {
                    exportId=t.id();String name=t.title().replaceAll("[\\\\/:*?\"<>|\\p{Cntrl}]"," ").trim();
                    startActivityForResult(new Intent(Intent.ACTION_CREATE_DOCUMENT).addCategory(Intent.CATEGORY_OPENABLE)
                            .setType(t.mime()).putExtra(Intent.EXTRA_TITLE,name+"."+t.ext()),EXPORT_FILE);
                }
                case 3 -> new AlertDialog.Builder(this).setTitle("Supprimer ce son ?").setMessage(t.title())
                        .setNegativeButton("Annuler",null).setPositiveButton("Supprimer",(d,w)->{
                            if(loaded(t.id())) {player.pause();player.clearMediaItems();}
                            library.remove(t);refresh();
                        }).show();
            }
            return true;
        });menu.show();
    }
    private void rename(Library.Track t) {
        FrameLayout wrap=new FrameLayout(this);ui.pad(wrap,24,6,24,0);
        EditText name=new EditText(this);name.setSingleLine(true);name.setText(t.title());name.selectAll();wrap.addView(name);
        new AlertDialog.Builder(this).setTitle("Renommer le son").setView(wrap)
                .setNegativeButton("Annuler",null).setPositiveButton("Enregistrer",(d,w)->{
                    library.rename(t,name.getText().toString());
                    if(loaded(t.id())) player.replaceMediaItem(0,library.byId(t.id()).mediaItem(library));
                    refresh();
                }).show();
    }
    @Override protected void onActivityResult(int request,int result,Intent data) {
        super.onActivityResult(request,result,data);
        if(result!=RESULT_OK || data==null || data.getData()==null) return;
        Uri uri=data.getData();
        if(request==PICK_FILE) {imports.add(uri,null);return;}
        if(request==EXPORT_FILE) {
            Library.Track track=library.byId(exportId);exportId=null;if(track==null) return;
            new Thread(()->{
                try(FileInputStream in=new FileInputStream(library.file(track));OutputStream out=getContentResolver().openOutputStream(uri,"wt")){
                    if(out==null) throw new java.io.IOException();
                    AudioFiles.copy(in,out,Long.MAX_VALUE);
                }catch(Exception e){runOnUiThread(()->message("L’exportation a échoué."));return;}
                runOnUiThread(()->message("Fichier audio exporté"));
            },"looptok-export").start();
        }
    }
    private void message(String text) {Toast.makeText(getApplicationContext(),text,Toast.LENGTH_SHORT).show();}
}
