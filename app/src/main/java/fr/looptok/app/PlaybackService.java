package fr.looptok.app;

import android.app.PendingIntent;
import android.content.Context;
import android.content.Intent;
import androidx.media3.common.AudioAttributes;
import androidx.media3.common.C;
import androidx.media3.common.MediaItem;
import androidx.media3.common.Player;
import androidx.media3.common.audio.AudioProcessor;
import androidx.media3.exoplayer.DefaultRenderersFactory;
import androidx.media3.exoplayer.ExoPlayer;
import androidx.media3.exoplayer.audio.AudioSink;
import androidx.media3.exoplayer.audio.DefaultAudioSink;
import androidx.media3.session.MediaSession;
import androidx.media3.session.MediaSessionService;

public final class PlaybackService extends MediaSessionService {
    private MediaSession session;
    private PlaybackLevels levels;

    @androidx.annotation.OptIn(markerClass = androidx.media3.common.util.UnstableApi.class)
    static ExoPlayer newPlayer(Context context, PlaybackGain gain) {
        DefaultRenderersFactory renderers = new DefaultRenderersFactory(context) {
            @Override protected AudioSink buildAudioSink(Context context, boolean floatOutput, boolean audioTrackParams) {
                return new DefaultAudioSink.Builder(context)
                        .setAudioProcessors(new AudioProcessor[]{gain}).build();
            }
        };
        ExoPlayer player = new ExoPlayer.Builder(context, renderers)
                .setAudioAttributes(new AudioAttributes.Builder().setUsage(C.USAGE_MEDIA)
                        .setContentType(C.AUDIO_CONTENT_TYPE_MUSIC).build(), true)
                .setWakeMode(C.WAKE_MODE_LOCAL)
                .setHandleAudioBecomingNoisy(true)
                .build();
        player.setRepeatMode(Player.REPEAT_MODE_ONE);
        return player;
    }

    @androidx.annotation.OptIn(markerClass = androidx.media3.common.util.UnstableApi.class)
    @Override public void onCreate() {
        super.onCreate();
        PlaybackGain gain = new PlaybackGain();
        levels = new PlaybackLevels(this, gain);
        ExoPlayer player = newPlayer(this, gain);
        player.addListener(new Player.Listener() {
            @Override public void onMediaItemTransition(MediaItem item, int reason) {
                levels.select(item == null ? null : item.mediaId);
            }
        });
        PendingIntent open = PendingIntent.getActivity(this, 0, new Intent(this, MainActivity.class)
                .setAction(Intent.ACTION_MAIN).addFlags(Intent.FLAG_ACTIVITY_SINGLE_TOP),
                PendingIntent.FLAG_IMMUTABLE | PendingIntent.FLAG_UPDATE_CURRENT);
        session = new MediaSession.Builder(this, player).setSessionActivity(open)
                .setCallback(new MediaSession.Callback() {
                    @Override public MediaSession.ConnectionResult onConnect(MediaSession s, MediaSession.ControllerInfo controller) {
                        boolean own = getPackageName().equals(controller.getPackageName());
                        if (!own && !controller.isTrusted()) return MediaSession.ConnectionResult.reject();
                        // Only the app can select local files. System controls can play, pause and seek.
                        Player.Commands.Builder commands = MediaSession.ConnectionResult.DEFAULT_PLAYER_COMMANDS.buildUpon();
                        commands.remove(Player.COMMAND_SET_REPEAT_MODE);
                        if (!own) {
                            commands.remove(Player.COMMAND_CHANGE_MEDIA_ITEMS);
                            commands.remove(Player.COMMAND_SET_MEDIA_ITEM);
                        }
                        return new MediaSession.ConnectionResult.AcceptedResultBuilder(s)
                                .setAvailablePlayerCommands(commands.build()).build();
                    }
                }).build();
    }

    @Override public MediaSession onGetSession(MediaSession.ControllerInfo controllerInfo) { return session; }
    @Override public void onDestroy() {
        if (levels != null) levels.close();
        if (session != null) {
            session.getPlayer().release();
            session.release();
        }
        super.onDestroy();
    }
}
