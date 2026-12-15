package fr.looptok.app;

import android.app.Activity;
import android.app.AlertDialog;
import android.content.Intent;
import android.graphics.Color;
import android.media.AudioManager;
import android.os.Build;
import android.os.Bundle;
import android.text.InputType;
import android.text.method.DigitsKeyListener;
import android.view.Gravity;
import android.view.View;
import android.view.WindowManager;
import android.view.inputmethod.EditorInfo;
import android.widget.EditText;
import android.widget.FrameLayout;
import android.widget.LinearLayout;
import android.widget.ProgressBar;
import android.widget.ScrollView;
import android.widget.TextView;
import android.widget.Toast;

import androidx.media3.common.PlaybackException;
import androidx.media3.common.Player;
import androidx.media3.exoplayer.ExoPlayer;

import java.util.Locale;

import static fr.looptok.app.Artwork.*;
import static fr.looptok.app.Ui.*;

@androidx.annotation.OptIn(markerClass = androidx.media3.common.util.UnstableApi.class)
public final class SoundEditorActivity extends Activity implements WaveformView.Listener {
    static final String TRACK = "track";
    static final String COPY = "copy";
    private static final int PLUM = 0xff694686;
    private Ui ui;
    private EditSession edit;
    private ExoPlayer player;
    private PlaybackLevels levels;
    private LinearLayout page;
    private Ui.Icon undo, redo, play;
    private TextView startTime, endTime, duration, clock, hint, save, copy;
    private View keep, remove;
    private WaveformView waveform;
    private AlertDialog dialog;
    private boolean ready;
    private final Runnable tick = new Runnable() {
        @Override public void run() {
            if (player == null || !player.isPlaying()) return;
            edit.cursor = Math.min(edit.to, edit.from + edit.sound.frame(player.getCurrentPosition()));
            updateClock();
            waveform.postDelayed(this, 40);
        }
    };

    @Override protected void onCreate(Bundle state) {
        super.onCreate(state);
        setVolumeControlStream(AudioManager.STREAM_MUSIC);
        edit = (EditSession) getLastNonConfigurationInstance();
        if (edit == null) {
            Library.Track track = Library.get(this).byId(getIntent().getStringExtra(TRACK));
            if (track == null) {
                finish();
                return;
            }
            edit = new EditSession(this, track);
        }
        if (Build.VERSION.SDK_INT >= 33)
            getOnBackInvokedDispatcher().registerOnBackInvokedCallback(
                    android.window.OnBackInvokedDispatcher.PRIORITY_DEFAULT, this::leave);
        ui = new Ui(this);
        ScrollView scroll = new ScrollView(this);
        scroll.setBackgroundColor(PAPER);
        scroll.setFillViewport(true);
        scroll.setVerticalScrollBarEnabled(false);
        setContentView(scroll);
        Ui.edgeToEdge(this, scroll);
        FrameLayout center = new FrameLayout(this);
        scroll.addView(center, new FrameLayout.LayoutParams(MATCH, WRAP));
        page = ui.column();
        ui.pad(page, 20, 6, 20, 20);
        int width = Math.min(ui.dp(560), getResources().getDisplayMetrics().widthPixels);
        center.addView(page, new FrameLayout.LayoutParams(width, MATCH, Gravity.TOP | Gravity.CENTER_HORIZONTAL));
        loading("Préparation du son…");
    }

    @Override public Object onRetainNonConfigurationInstance() { return edit; }

    @Override protected void onStart() {
        super.onStart();
        if (edit != null) edit.attach(this::render);
    }

    @Override protected void onStop() {
        if (edit != null) edit.detach();
        releasePlayer();
        super.onStop();
    }

    @Override protected void onDestroy() {
        if (dialog != null) dialog.dismiss();
        if (edit != null && !isChangingConfigurations()) edit.close();
        super.onDestroy();
    }

    @Override public void onBackPressed() { leave(); }

    private void leave() {
        if (edit.saving) return;
        if (!edit.changed() && (edit.timeline == null || !edit.partial())) {
            finish();
            return;
        }
        pause();
        dialog = new AlertDialog.Builder(this).setTitle("Abandonner les modifications ?")
                .setNegativeButton("Continuer l’édition", null)
                .setPositiveButton("Abandonner", (d, w) -> finish()).show();
    }

    private void loading(String message) {
        ready = false;
        page.removeAllViews();
        page.setGravity(Gravity.CENTER);
        page.addView(new ProgressBar(this), ui.lp(34, 34));
        ui.gap(page, 16);
        TextView label = ui.text(message, 15, 560, MUTED);
        label.setGravity(Gravity.CENTER);
        page.addView(label, ui.lp(MATCH, WRAP));
    }

    private void render() {
        if (edit.saved != null) {
            setResult(RESULT_OK, new Intent().putExtra(TRACK, edit.saved.id())
                    .putExtra(COPY, !edit.saved.id().equals(edit.track.id())));
            finish();
            return;
        }
        if (edit.saving) {
            releasePlayer();
            loading("Enregistrement du son…");
            return;
        }
        if (edit.error != null) {
            String message = edit.error;
            edit.error = null;
            if (edit.sound == null) {
                Toast.makeText(this, message, Toast.LENGTH_LONG).show();
                finish();
                return;
            }
            dialog = new AlertDialog.Builder(this).setMessage(message).setPositiveButton("Fermer", null).show();
        }
        if (edit.sound == null) return;
        if (!ready) buildEditor();
        updateSelection();
    }

    private void buildEditor() {
        page.removeAllViews();
        page.setGravity(Gravity.TOP);
        LinearLayout header = ui.row();
        header.addView(ui.action("back", "Retour", INK, Color.TRANSPARENT, 0, 23, v -> leave()), ui.lp(44, 48));
        TextView title = ui.text("Éditeur de son", 22, 730, INK);
        title.setLetterSpacing(-.04f);
        header.addView(title, new LinearLayout.LayoutParams(0, WRAP, 1));
        undo = ui.action("undo", "Annuler la dernière coupe", INK, Color.TRANSPARENT, 0, 23, v -> {
            if (edit.partial()) {
                select(0, edit.timeline.frames);
            } else {
                stopPreview();
                edit.undo();
                updateSelection();
            }
        });
        redo = ui.action("redo", "Rétablir la coupe", INK, Color.TRANSPARENT, 0, 23, v -> {
            stopPreview();
            edit.redo();
            updateSelection();
        });
        header.addView(undo, ui.lp(44, 48));
        header.addView(redo, ui.lp(44, 48));
        page.addView(header, ui.lp(MATCH, WRAP));
        ui.gap(page, 22);

        LinearLayout track = ui.row();
        track.addView(new Artwork(this, edit.track.id(), true), ui.lp(49, 49));
        ui.gap(track, 13);
        LinearLayout info = ui.column();
        TextView name = ui.text(edit.track.title(), 18, 690, INK);
        ui.lines(name, 2);
        info.addView(name);
        ui.gap(info, 4);
        duration = ui.text("", 13, 500, MUTED);
        ui.lines(duration, 1);
        info.addView(duration);
        track.addView(info, new LinearLayout.LayoutParams(0, WRAP, 1));
        page.addView(track, ui.lp(MATCH, WRAP));
        ui.gap(page, 21);

        LinearLayout panel = ui.column();
        panel.setBackground(ui.shape(CARD, 26, 0));
        ui.pad(panel, 13, 13, 13, 17);
        LinearLayout bounds = ui.row();
        bounds.addView(timeField(true), new LinearLayout.LayoutParams(0, WRAP, 1));
        ui.gap(bounds, 12);
        bounds.addView(timeField(false), new LinearLayout.LayoutParams(0, WRAP, 1));
        panel.addView(bounds, ui.lp(MATCH, WRAP));
        ui.gap(panel, 14);
        waveform = new WaveformView(ui, edit, this);
        panel.addView(waveform, ui.lp(MATCH, 146));
        ui.gap(panel, 14);
        LinearLayout controls = ui.row();
        ui.pad(controls, 5, 0, 5, 0);
        play = ui.action("play", "Écouter la sélection en boucle", Color.WHITE, INK, 0, 23, v -> toggle());
        controls.addView(play, ui.lp(50, 50));
        ui.gap(controls, 12);
        LinearLayout position = ui.column();
        TextView caption = ui.text("Écoute en boucle", 12, 550, MUTED);
        position.addView(caption);
        ui.gap(position, 3);
        clock = ui.text("", 15, 670, INK);
        clock.setFontFeatureSettings("tnum");
        position.addView(clock);
        controls.addView(position, new LinearLayout.LayoutParams(0, WRAP, 1));
        controls.addView(ui.icon("loop", PLUM, 26), ui.lp(30, 30));
        panel.addView(controls, ui.lp(MATCH, WRAP));
        page.addView(panel, ui.lp(MATCH, WRAP));
        ui.gap(page, 18);

        hint = ui.text("", 14, 470, MUTED);
        hint.setGravity(Gravity.CENTER);
        page.addView(hint, ui.lp(MATCH, WRAP));
        ui.gap(page, 14);
        LinearLayout actions = ui.row();
        keep = editAction("trim", "Garder", true);
        remove = editAction("cut", "Retirer", false);
        actions.addView(keep, new LinearLayout.LayoutParams(0, WRAP, 1));
        ui.gap(actions, 12);
        actions.addView(remove, new LinearLayout.LayoutParams(0, WRAP, 1));
        page.addView(actions, ui.lp(MATCH, WRAP));

        page.addView(new View(this), new LinearLayout.LayoutParams(1, ui.dp(32), 1));
        save = ui.button("Enregistrer", true, v -> confirmReplace());
        copy = ui.button("Enregistrer en copie", false, v -> edit.save(true));
        page.addView(save, ui.lp(MATCH, WRAP));
        ui.gap(page, 10);
        page.addView(copy, ui.lp(MATCH, WRAP));
        ready = true;
    }

    private View timeField(boolean start) {
        LinearLayout field = ui.column();
        field.setBackground(ui.touch(Color.WHITE, 15, LINE));
        ui.pad(field, 13, 9, 13, 9);
        field.addView(ui.text(start ? "Début" : "Fin", 12, 550, MUTED));
        ui.gap(field, 2);
        TextView time = ui.text("", 16, 670, PLUM);
        time.setFontFeatureSettings("tnum");
        field.addView(time);
        if (start) startTime = time;
        else endTime = time;
        field.setFocusable(true);
        field.setOnClickListener(v -> preciseTime(start));
        return field;
    }

    private View editAction(String icon, String label, boolean keepSelection) {
        LinearLayout button = ui.row();
        button.setGravity(Gravity.CENTER);
        button.setFocusable(true);
        button.setMinimumHeight(ui.dp(50));
        button.setBackground(ui.touch(0xffede3f6, 25, 0));
        button.addView(ui.icon(icon, PLUM, 20), ui.lp(22, 22));
        ui.gap(button, 7);
        button.addView(ui.text(label, 15, 680, PLUM));
        button.setContentDescription(label + " la sélection");
        button.setOnClickListener(v -> {
            stopPreview();
            edit.apply(keepSelection);
            updateSelection();
        });
        return button;
    }

    private void confirmReplace() {
        pause();
        dialog = new AlertDialog.Builder(this).setTitle("Remplacer le son ?")
                .setMessage("Le montage remplacera le son d’origine dans ta bibliothèque.")
                .setNegativeButton("Annuler", null)
                .setPositiveButton("Remplacer", (d, w) -> edit.save(false)).show();
    }

    private static void enabled(View view, boolean enabled) {
        view.setEnabled(enabled);
        view.setAlpha(enabled ? 1f : .38f);
    }

    private void updateSelection() {
        boolean partial = edit.partial();
        undo.setContentDescription(partial ? "Annuler la sélection" : "Annuler la dernière coupe");
        enabled(undo, partial || edit.changed());
        enabled(redo, edit.canRedo() && !partial);
        enabled(keep, partial);
        enabled(remove, partial);
        enabled(save, edit.changed() && !partial);
        enabled(copy, edit.changed() && !partial);
        startTime.setText(time(edit.from, true));
        endTime.setText(time(edit.to, true));
        String artist = edit.track.artist();
        duration.setText(time(edit.timeline.frames, false) + (artist.isEmpty() ? "" : "  ·  " + artist));
        if (partial) hint.setText("Garde ou retire le passage sélectionné.");
        else if (edit.changed()) hint.setText("Fais une autre coupe ou enregistre le son.");
        else hint.setText("Déplace les poignées pour choisir un passage.");
        updateClock();
    }

    @Override public void select(long from, long to) {
        if (from == edit.from && to == edit.to) return;
        stopPreview();
        edit.from = edit.cursor = from;
        edit.to = to;
        updateSelection();
    }

    @Override public void seek(long frame) {
        edit.cursor = frame;
        if (player != null && player.getMediaItemCount() > 0) player.seekTo(edit.sound.millis(frame - edit.from));
        updateClock();
    }

    private void updateClock() {
        clock.setText(time(edit.cursor - edit.from, false) + " / " + time(edit.to - edit.from, false));
        waveform.invalidate();
    }

    private String time(long frame, boolean precise) {
        long ms = edit.sound.millis(frame);
        return String.format(Locale.ROOT, precise ? "%d:%02d,%03d" : "%d:%02d,%02d",
                ms / 60000, ms / 1000 % 60, precise ? ms % 1000 : ms / 10 % 100);
    }

    private void preciseTime(boolean start) {
        pause();
        FrameLayout wrap = new FrameLayout(this);
        ui.pad(wrap, 24, 6, 24, 0);
        EditText input = new EditText(this);
        input.setSingleLine();
        input.setInputType(InputType.TYPE_CLASS_NUMBER | InputType.TYPE_NUMBER_FLAG_DECIMAL);
        input.setKeyListener(DigitsKeyListener.getInstance("0123456789,."));
        input.setImeOptions(EditorInfo.IME_ACTION_DONE);
        long value = edit.sound.millis(start ? edit.from : edit.to);
        input.setText(String.format(Locale.FRANCE, "%.3f", value / 1000.0));
        input.selectAll();
        wrap.addView(input);
        AlertDialog field = new AlertDialog.Builder(this).setTitle(start ? "Début en secondes" : "Fin en secondes")
                .setView(wrap).setNegativeButton("Annuler", null).setPositiveButton("Valider", null).create();
        dialog = field;
        field.setOnShowListener(d -> {
            View ok = field.getButton(AlertDialog.BUTTON_POSITIVE);
            ok.setOnClickListener(v -> {
                try {
                    double seconds = Double.parseDouble(input.getText().toString().replace(',', '.'));
                    if (!Double.isFinite(seconds) || seconds < 0 || seconds * 1000 > edit.sound.millis(edit.timeline.frames) + .5)
                        throw new NumberFormatException();
                    long ms = Math.round(seconds * 1000);
                    if (ms == value) {
                        field.dismiss();
                        return;
                    }
                    long frame = ms == edit.sound.millis(edit.timeline.frames) ? edit.timeline.frames : edit.sound.frame(ms);
                    long from = start ? frame : edit.from;
                    long to = start ? edit.to : frame;
                    if (from >= to || to > edit.timeline.frames) throw new NumberFormatException();
                    select(from, to);
                    field.dismiss();
                } catch (NumberFormatException invalid) {
                    input.setError(start ? "Choisis un début avant la fin." : "Choisis une fin dans le son, après le début.");
                }
            });
            input.setOnEditorActionListener((v, action, event) -> { ok.performClick(); return true; });
        });
        input.requestFocus();
        field.getWindow().setSoftInputMode(WindowManager.LayoutParams.SOFT_INPUT_STATE_ALWAYS_VISIBLE);
        field.show();
    }

    private void toggle() {
        if (player != null && player.getPlayWhenReady()) {
            pause();
            return;
        }
        if (player == null) {
            PlaybackGain gain = new PlaybackGain();
            levels = new PlaybackLevels(this, gain);
            levels.select(edit.track.id());
            player = PlaybackService.newPlayer(this, gain);
            player.addListener(new Player.Listener() {
                @Override public void onEvents(Player p, Player.Events events) {
                    if (player != p) return;
                    boolean playing = p.getPlayWhenReady();
                    play.kind(playing ? "pause" : "play");
                    play.setContentDescription(playing ? "Mettre en pause" : "Écouter la sélection en boucle");
                    waveform.removeCallbacks(tick);
                    if (p.isPlaying()) waveform.post(tick);
                }
                @Override public void onPlayerError(PlaybackException error) {
                    stopPreview();
                    Toast.makeText(SoundEditorActivity.this, "Impossible d’écouter ce passage.", Toast.LENGTH_SHORT).show();
                }
            });
        }
        if (player.getMediaItemCount() == 0) {
            EditTimeline range = edit.timeline.keep(edit.from, edit.to);
            player.setMediaSource(EditedWave.preview(edit.sound, range), edit.sound.millis(edit.cursor - edit.from));
            player.prepare();
        }
        player.play();
    }

    private void pause() {
        if (player != null) player.pause();
    }

    private void stopPreview() {
        if (player == null) return;
        waveform.removeCallbacks(tick);
        player.pause();
        player.clearMediaItems();
    }

    private void releasePlayer() {
        if (player == null) return;
        waveform.removeCallbacks(tick);
        player.release();
        player = null;
        levels.close();
        levels = null;
        play.kind("play");
        play.setContentDescription("Écouter la sélection en boucle");
    }
}
