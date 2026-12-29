package com.fntv.app;

import android.content.Context;
import android.content.SharedPreferences;
import android.graphics.Color;
import android.media.AudioManager;
import android.os.Build;
import android.os.Bundle;
import android.os.Handler;
import android.os.Looper;
import android.provider.Settings;
import android.util.Log;
import android.view.KeyEvent;
import android.view.Gravity;
import android.view.LayoutInflater;
import android.view.MotionEvent;
import android.view.View;
import android.view.ViewConfiguration;
import android.view.ViewGroup;
import android.view.Display;
import android.view.Window;
import android.view.WindowManager;
import android.widget.*;
import androidx.appcompat.app.AppCompatActivity;
import android.content.pm.ActivityInfo;
import com.fntv.app.api.FnApiManager;
import com.fntv.app.api.model.*;
import com.fntv.app.core.Prefs;
import com.fntv.app.data.AuthRepository;
import com.google.android.exoplayer2.mediacodec.MediaCodecInfo;
import com.google.android.exoplayer2.mediacodec.MediaCodecSelector;
import com.fntv.app.ui.Ui;
import com.fntv.app.data.MediaRepository;
import com.google.android.exoplayer2.*;
import com.google.android.exoplayer2.source.ProgressiveMediaSource;
import com.google.android.exoplayer2.source.DefaultMediaSourceFactory;

import com.google.android.exoplayer2.extractor.DefaultExtractorsFactory;
import com.google.android.exoplayer2.trackselection.DefaultTrackSelector;
import com.google.android.exoplayer2.ui.PlayerView;
import com.google.android.exoplayer2.ui.SubtitleView;
import com.google.android.exoplayer2.ui.CaptionStyleCompat;
import java.util.HashMap;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;

public class PlayerActivity extends AppCompatActivity {
    public static final String EXTRA_QUALITY_WORK_GUID = "quality_work_guid";

    private PlayerView playerView;
    private SimpleExoPlayer player;
    private TextView tvBuffering, tvTime, infoText;
    private SeekBar seekBar;
    private Button btnRewind, btnForward, btnSpeed, btnRatio, btnInfo, btnCloseInfo, btnEpisodeList, btnNextEp, btnDanmu, btnHdrToggle, btnQuality;
    private View btnPlayPause;
    private ImageView ivPlayPause;
    private TextView tvPlayPause;
    private android.widget.ImageView btnBack;
    private ImageView btnLock;
    private TextView tvTitle, tvDanmuStatus, tvDanmuMatch, tvSpeedHint, infoTextAudio, infoTextExtra;
    private Button btnCloudMode, btnBrightness, btnSkip, btnSubtitleStyle;
    private boolean introSkipped = false, outroSkipped = false;
    private float speedBeforeLongPress = 1.0f;
    private DanmuView danmuView;
    private View controller, infoPanel, topBar, topScrim, bottomScrim;
    private boolean isLocked = false;
    private DanmuManager danmuManager;
    private QualitySelectHelper qualityHelper;
    private retrofit2.Call<ApiResponse<PlayInfoResponse>> playInfoCall;
    private boolean playInfoFailed;
    private SubtitleMergeOverlay subtitleMerge;

    private Handler handler = new Handler(Looper.getMainLooper());
    private final Runnable infoRefreshR = new Runnable() {
        @Override public void run() {
            if (infoVis) {
                updateInfo();
                handler.postDelayed(this, 1000);
            }
        }
    };
    private String itemGuid, baseUrl, itemTitle, itemTV, itemPoster, itemCategory, parentGuid;
    private long itemDuration;
    private FnApiManager apiManager;
    private String mediaGuid, videoGuid, audioGuid, subtitleGuid, resolution;
    private boolean seeked = false, ctrlVis = false, infoVis = false;
    private long seekTs = 0;
    private float[] speeds = {1.0f, 1.25f, 1.5f, 2.0f, 0.5f, 0.75f};
    private int speedIdx = 0, ratioIdx = 0;
    private boolean isHwDecode = true;
    private EpisodeManager episodeManager;
    private int seasonNumber = 1;
    private long backPressedTime = 0;
    private CloudStreamManager cloudStreamManager;
    private boolean useHls = false;
    private int seekStep = 10000;
    private int bufferTimeMs = 30000;
    private int streamBitrate = 0; // bps 来自 stream API
    private Runnable seekCommitR;
    private long pendingSeekMs = -1;
    private String savedPlaybackUrl = null; // 当前播放地址（用于硬解失败后切软解重试）
    private boolean savedPlaybackUsesExternalSubtitles;
    private String customQualityRes = "";   // 非原画时的分辨率
    private int customQualityBitrate = 0;   // 非原画时的码率
    private String customPlayLink = "";     // 非原画时的 play_link
    private static final String TAG = "Player";

    private boolean legacyTranscode;
    private Boolean disableTextOnSourceChange;

    private static final int GESTURE_NONE = 0;
    private static final int GESTURE_SEEK = 1;
    private static final int GESTURE_BRIGHTNESS = 2;
    private static final int GESTURE_VOLUME = 3;
    private static final long GESTURE_OVERLAY_HIDE_MS = 1200L;
    private static final int GESTURE_UI_NONE = 0;
    private static final int GESTURE_UI_PILL = 1;
    private static final int GESTURE_UI_SEEK = 2;

    private AudioManager audioManager;
    private View gestureOverlay, gesturePill, gestureSeekGroup;
    private ImageView gesturePillIcon;
    private ProgressBar gesturePillBar;
    private TextView gestureSeekTime;
    private SeekBar gestureSeekBar;
    private int gestureUiMode = GESTURE_UI_NONE;
    private int gestureHideGeneration = 0;

    private static final int[] RATIO_MODES = {0, 1, 2};
    private static final String[] RATIO_LABELS = {"适应", "拉伸", "缩放"};
    private String actualVideoDecoder = "";
    private String actualAudioDecoder = "";
    // 流 API 探测数据
    private String streamVCodec = "", streamVProfile = "", streamVPixFmt = "", streamVColor = "", streamVFps = "";
    private int streamVWidth = 0, streamVHeight = 0, streamVBitDepth = 0;
    private boolean streamVHdr = false;
    private long streamFileSize = 0;
    private int streamDuration = 0; // 秒
    private String streamContainer = "";
    private String streamResolution = "";
    private boolean hdrNotified = false; // HDR 已提示过一次
    private boolean firstReady = true;   // 首次进入 READY（用于控制初始 UI 显示）
    private java.util.List<StreamResponse.AudioStreamInfo> streamAudioTracks;
    private java.util.List<StreamResponse.SubtitleStreamInfo> streamSubtitleTracks;


    @Override
    protected void onCreate(Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);
        setContentView(R.layout.activity_player);
        Ui.noTintAll(getWindow().getDecorView());
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.LOLLIPOP) {
            getWindow().setStatusBarColor(Color.BLACK);
            getWindow().setNavigationBarColor(Color.BLACK);
        }

        apiManager = FnApiManager.getInstance();
        audioManager = (AudioManager) getSystemService(Context.AUDIO_SERVICE);
        SharedPreferences prefs = getSharedPreferences("fntv_prefs", MODE_PRIVATE);
        baseUrl = prefs.getString("host", "").replaceAll("/+$", "");
        AuthRepository.prepare(this, baseUrl);
        if (apiManager.getApi() == null) {
            Toast.makeText(this, "未配置服务器", Toast.LENGTH_LONG).show();
            finish();
            return;
        }
        isHwDecode = "hardware".equals(prefs.getString("decoder_mode", "hardware"));

        itemGuid = getIntent().getStringExtra("guid");
        seekTs = getIntent().getLongExtra("ts", 0) * 1000L;
        itemDuration = getIntent().getLongExtra("duration", 0);
        itemTitle = getIntent().getStringExtra("title");
        itemTV = getIntent().getStringExtra("tv_title");
        itemPoster = getIntent().getStringExtra("poster");
        itemCategory = getIntent().getStringExtra("category");
        parentGuid = getIntent().getStringExtra("parent_guid");

        playerView = findViewById(R.id.playerView);
        tvBuffering = findViewById(R.id.tvBuffering);
        tvTime = findViewById(R.id.tvTime);
        seekBar = findViewById(R.id.seekBar);
        btnPlayPause = findViewById(R.id.btnPlayPause);
        ivPlayPause = findViewById(R.id.ivPlayPause);
        tvPlayPause = findViewById(R.id.tvPlayPause);
        btnRewind = findViewById(R.id.btnRewind);
        btnForward = findViewById(R.id.btnForward);
        btnSpeed = findViewById(R.id.btnSpeed);
        btnRatio = findViewById(R.id.btnRatio);
        btnInfo = findViewById(R.id.btnInfo);
        btnQuality = findViewById(R.id.btnQuality);
        btnCloseInfo = findViewById(R.id.btnCloseInfo);
        btnEpisodeList = findViewById(R.id.btnEpisodeList);
        btnNextEp = findViewById(R.id.btnNextEp);
        btnBack = findViewById(R.id.btnBack);
        btnDanmu = findViewById(R.id.btnDanmu);
        danmuView = findViewById(R.id.danmuView);
        btnLock = (ImageView) findViewById(R.id.btnLock);
        tvTitle = findViewById(R.id.tvTitle);
        tvDanmuStatus = findViewById(R.id.tvDanmuStatus);
        btnCloudMode = findViewById(R.id.btnCloudMode);
        tvDanmuMatch = findViewById(R.id.tvDanmuMatch);
        tvSpeedHint = findViewById(R.id.tvSpeedHint);
        topBar = findViewById(R.id.topBar);
        topScrim = findViewById(R.id.topScrim);
        bottomScrim = findViewById(R.id.bottomScrim);
        // 顶栏整体下移到状态栏下方，内部固定高度保证标题和返回键完整居中
        int statusBar = Ui.statusBarHeight(this);
        ViewGroup.LayoutParams topLp = topBar.getLayoutParams();
        topLp.height = Ui.dp(this, 56);
        if (topLp instanceof ViewGroup.MarginLayoutParams) {
            ((ViewGroup.MarginLayoutParams) topLp).topMargin = statusBar;
        }
        topBar.setLayoutParams(topLp);
        topBar.bringToFront();
        btnBack.setColorFilter(Color.WHITE);
        btnCloudMode = findViewById(R.id.btnCloudMode);
        btnCloudMode.setSingleLine(true);
        controller = findViewById(R.id.controller);
        controller.setOnTouchListener((v, e) -> true);
        topBar.setOnTouchListener((v, e) -> true);
        infoPanel = findViewById(R.id.infoPanel);
        infoText = findViewById(R.id.infoText);
        infoTextAudio = findViewById(R.id.infoTextAudio);
        infoTextExtra = findViewById(R.id.infoTextExtra);

        SharedPreferences sp = getSharedPreferences("fntv_prefs", MODE_PRIVATE);
        seekStep = sp.getInt("seek_step", 10) * 1000;
        bufferTimeMs = sp.getInt("buffer_time", 30) * 1000;

        initPlayer();

        danmuManager = new DanmuManager(this, new DanmuManager.DataProvider() {
            @Override public Player getPlayer() { return player; }
            @Override public long getItemDuration() { return itemDuration; }
            @Override public String getItemTV() { return itemTV; }
            @Override public String getItemTitle() { return itemTitle; }
            @Override public String getItemGuid() { return itemGuid; }
            @Override public String getParentGuid() { return parentGuid; }
        }, danmuView, tvDanmuStatus, tvDanmuMatch, btnDanmu, prefs);
        danmuManager.initFromPrefs();

        // 字幕合并覆层
        FrameLayout playerRoot = (FrameLayout) playerView.getParent();
        subtitleMerge = new SubtitleMergeOverlay(playerRoot);
        if (playerView.getSubtitleView() != null) {
            playerView.getSubtitleView().setVisibility(View.GONE);
            subtitleMerge.setSubtitleView(playerView.getSubtitleView());
        }
        applySubtitleStyle();
        // 窗口尺寸变化（横竖屏/分屏）时重算字幕位置
        final int[] lastRootHeight = {playerRoot.getHeight()};
        playerRoot.addOnLayoutChangeListener((v, l, t, r, b, ol, ot, or, ob) -> {
            int h = b - t;
            if (h > 0 && h != lastRootHeight[0]) {
                lastRootHeight[0] = h;
                applySubtitleStyle();
            }
        });

        findViewById(android.R.id.content).setOnTouchListener(new View.OnTouchListener() {
            private boolean longPressing = false;
            private final Handler longPressHandler = new Handler(Looper.getMainLooper());
            private final int touchSlop = ViewConfiguration.get(PlayerActivity.this).getScaledTouchSlop();
            private int gesture = GESTURE_NONE;
            private float downX, downY;
            private long seekStartPos = 0, seekTargetPos = 0;
            private float brightnessStartFrac = 1f;
            private int brightnessOrigPref = 100;
            private int volumeStart = 0, volumeMax = 1;

            @Override public boolean onTouch(View v, MotionEvent event) {
                if (isLocked) {
                    if (event.getActionMasked() == MotionEvent.ACTION_DOWN) {
                        showCtrl(true);
                    }
                    return true;
                }
                final int viewW = Math.max(1, v.getWidth());
                final int viewH = Math.max(1, v.getHeight());
                switch (event.getActionMasked()) {
                    case MotionEvent.ACTION_DOWN:
                        downX = event.getX();
                        downY = event.getY();
                        gesture = GESTURE_NONE;
                        longPressing = false;
                        longPressHandler.removeCallbacksAndMessages(null);
                        longPressHandler.postDelayed(() -> {
                            if (isLocked || gesture != GESTURE_NONE) return;
                            longPressing = true;
                            if (player != null) {
                                speedBeforeLongPress = player.getPlaybackParameters().speed;
                                player.setPlaybackSpeed(2.0f);
                                danmuView.setPlaybackSpeed(2.0f);
                                showCtrl(false);
                                if (tvSpeedHint != null) {
                                    tvSpeedHint.setVisibility(View.VISIBLE);
                                }
                            }
                        }, 500);
                        return true;
                    case MotionEvent.ACTION_MOVE: {
                        if (longPressing) return true;
                        float dx = event.getX() - downX;
                        float dy = event.getY() - downY;
                        boolean startedNow = false;
                        if (gesture == GESTURE_NONE) {
                            if (Math.abs(dx) < touchSlop && Math.abs(dy) < touchSlop) {
                                return true;
                            }
                            // 开始滑动：取消长按倍速
                            longPressHandler.removeCallbacksAndMessages(null);
                            if (Math.abs(dx) > Math.abs(dy)) {
                                long dur = player != null ? player.getDuration() : 0;
                                if (dur <= 0) return true;
                                gesture = GESTURE_SEEK;
                                seekStartPos = pendingSeekMs >= 0 ? pendingSeekMs
                                        : (player != null ? Math.max(0, player.getCurrentPosition()) : 0);
                                seekStartPos = Math.max(0, Math.min(seekStartPos, dur));
                                seekTargetPos = seekStartPos;
                                if (seekCommitR != null) {
                                    handler.removeCallbacks(seekCommitR);
                                    seekCommitR = null;
                                }
                                if (pendingSeekMs < 0) pendingSeekMs = seekTargetPos;
                                startedNow = true;
                            } else if (downX < viewW / 2f) {
                                // 左半屏上下滑：亮度
                                gesture = GESTURE_BRIGHTNESS;
                                SharedPreferences sp = getSharedPreferences("fntv_prefs", MODE_PRIVATE);
                                brightnessOrigPref = sp.getInt("video_brightness", 100);
                                brightnessStartFrac = currentBrightnessFraction();
                                startedNow = true;
                            } else {
                                // 右半屏上下滑：音量
                                if (audioManager == null) return true;
                                gesture = GESTURE_VOLUME;
                                volumeMax = Math.max(1, audioManager.getStreamMaxVolume(AudioManager.STREAM_MUSIC));
                                volumeStart = audioManager.getStreamVolume(AudioManager.STREAM_MUSIC);
                                startedNow = true;
                            }
                        }
                        if (startedNow) prepareGestureUi();
                        if (gesture == GESTURE_SEEK) {
                            long dur = player != null ? player.getDuration() : 0;
                            if (dur <= 0) return true;
                            long seekRange = Math.min(Math.max(dur, 30000L), 180000L);
                            long delta = Math.round(dx / (float) viewW * seekRange);
                            long target = Math.max(0, Math.min(dur, seekStartPos + delta));
                            seekTargetPos = target;
                            pendingSeekMs = target;
                            if (seekBar != null) seekBar.setProgress((int) target);
                            if (tvTime != null) {
                                tvTime.setText(FormatUtils.fmt(target) + " / " + FormatUtils.fmt(dur));
                            }
                            showGestureSeek(target, dur);
                        } else if (gesture == GESTURE_BRIGHTNESS) {
                            float frac = brightnessStartFrac - dy / viewH;
                            frac = Math.max(0.01f, Math.min(1f, frac));
                            setWindowBrightnessFraction(frac);
                            showGesturePill(R.drawable.ic_gesture_brightness,
                                    Math.round(frac * 100));
                        } else if (gesture == GESTURE_VOLUME) {
                            if (audioManager == null) return true;
                            int newVol = Math.round(volumeStart - dy / viewH * volumeMax);
                            newVol = Math.max(0, Math.min(volumeMax, newVol));
                            int cur = audioManager.getStreamVolume(AudioManager.STREAM_MUSIC);
                            if (cur != newVol) {
                                audioManager.setStreamVolume(AudioManager.STREAM_MUSIC, newVol, 0);
                            }
                            showGesturePill(R.drawable.ic_gesture_volume,
                                    Math.round(newVol * 100f / volumeMax));
                        }
                        return true;
                    }
                    case MotionEvent.ACTION_POINTER_DOWN:
                        return true;
                    case MotionEvent.ACTION_UP:
                    case MotionEvent.ACTION_CANCEL: {
                        boolean cancelled = event.getActionMasked() == MotionEvent.ACTION_CANCEL;
                        longPressHandler.removeCallbacksAndMessages(null);
                        if (longPressing) {
                            longPressing = false;
                            if (player != null) {
                                player.setPlaybackSpeed(speedBeforeLongPress);
                                danmuView.setPlaybackSpeed(speedBeforeLongPress);
                            }
                            if (tvSpeedHint != null) {
                                tvSpeedHint.setVisibility(View.GONE);
                            }
                            return true;
                        }
                        int finishedGesture = gesture;
                        gesture = GESTURE_NONE;
                        if (finishedGesture == GESTURE_SEEK) {
                            long dur = player != null ? player.getDuration() : 0;
                            if (!cancelled && player != null) {
                                long target = Math.max(0, Math.min(seekTargetPos, dur > 0 ? dur : seekTargetPos));
                                player.seekTo(target);
                                if (danmuManager != null) danmuManager.onSeekTo(target);
                                if (seekBar != null) seekBar.setProgress((int) target);
                                if (tvTime != null) {
                                    tvTime.setText(FormatUtils.fmt(target) + " / " + FormatUtils.fmt(dur));
                                }
                                showGestureSeek(target, dur);
                            } else if (player != null) {
                                long cur = Math.max(0, player.getCurrentPosition());
                                if (seekBar != null) seekBar.setProgress((int) cur);
                                if (tvTime != null) {
                                    tvTime.setText(FormatUtils.fmt(cur) + " / " + FormatUtils.fmt(dur));
                                }
                            }
                            pendingSeekMs = -1;
                            scheduleGestureOverlayHide(cancelled ? 200 : GESTURE_OVERLAY_HIDE_MS);
                            return true;
                        } else if (finishedGesture == GESTURE_BRIGHTNESS) {
                            if (cancelled) {
                                applyBrightness(brightnessOrigPref);
                            } else {
                                int saved = Math.round(currentBrightnessFraction() * 100f);
                                if (saved >= 100) saved = 101; // 100 保留为跟随系统默认亮度
                                if (saved < 0) saved = 0;
                                getSharedPreferences("fntv_prefs", MODE_PRIVATE)
                                        .edit().putInt("video_brightness", saved).apply();
                                applyBrightness(saved);
                            }
                            scheduleGestureOverlayHide(cancelled ? 200 : GESTURE_OVERLAY_HIDE_MS);
                            return true;
                        } else if (finishedGesture == GESTURE_VOLUME) {
                            if (cancelled && audioManager != null) {
                                audioManager.setStreamVolume(AudioManager.STREAM_MUSIC, volumeStart, 0);
                            }
                            scheduleGestureOverlayHide(cancelled ? 200 : GESTURE_OVERLAY_HIDE_MS);
                            return true;
                        }
                        if (cancelled) return true;
                        if (ctrlVis) {
                            showCtrl(false);
                        } else {
                            showCtrl(true);
                        }
                        return true;
                    }
                }
                return false;
            }
        });

        episodeManager = new EpisodeManager(new EpisodeManager.Callback() {
            @Override public String getBaseUrl() { return baseUrl; }
            @Override public String getParentGuid() { return parentGuid; }
            @Override public String getItemGuid() { return itemGuid; }
            @Override public int getEpisodeNumber() { return getIntent().getIntExtra("episode_number", 0); }
            @Override public FnApiManager getApiManager() { return apiManager; }
            @Override public Context getContext() { return PlayerActivity.this; }
            @Override public void onSwitchEpisode(String guid, String title) {
                stopSave();
                if (player != null) {
                    player.stop();
                }
                introSkipped = false;
                outroSkipped = false;
                itemGuid = guid;
                itemTitle = title;
                mediaGuid = null;
                seeked = false;
                seekTs = 0;
                episodeManager.reset();
                loadPlayInfo();
            }
        }, btnEpisodeList, btnNextEp);

        btnPlayPause.setOnClickListener(v -> togglePlay());
        btnRewind.setOnClickListener(v -> seekRel(-seekStep));
        btnForward.setOnClickListener(v -> seekRel(seekStep));
        btnRewind.setText("-" + (seekStep / 1000) + "秒");
        btnForward.setText("+" + (seekStep / 1000) + "秒");
        btnSpeed.setOnClickListener(v -> cycleSpeed());
        btnRatio.setOnClickListener(v -> cycleRatio());
        btnInfo.setOnClickListener(v -> toggleInfo());
        qualityHelper = new QualitySelectHelper(this, apiManager,
                new QualitySelectHelper.QualityCallback() {
                    @Override public void onOriginalSelected() {
                        preserveSubtitleVisibility();
                        getSharedPreferences("fntv_prefs", MODE_PRIVATE)
                                .edit().putInt("stream_quality_level", 0).apply();
                        cloudStreamManager.reloadPlayback();
                    }
                    @Override public void onPlayLinkChanged(String playLink, String res, int bps) {
                        if (player == null) {
                            return;
                        }
                        preserveSubtitleVisibility();
                        long positionMs = Math.max(0, player.getCurrentPosition());
                        customQualityRes = res;
                        customQualityBitrate = bps;
                        customPlayLink = playLink;
                        seekTs = 0;
                        preparePlayback(getPlaybackConfig(), positionMs);
                    }
                    @Override public boolean hasSelectedSubtitle() {
                        return player != null && player.getCurrentTracks().isTypeSelected(C.TRACK_TYPE_TEXT);
                    }
                    @Override public String getMediaGuid() { return mediaGuid; }
                    @Override public String getAccount() {
                        return getSharedPreferences("fntv_prefs", MODE_PRIVATE).getString("user", "video");
                    }
                    @Override public long getPlaybackPosition() {
                        return player != null ? player.getCurrentPosition() / 1000 : 0;
                    }
                });
        if (btnQuality != null) {
            btnQuality.setOnClickListener(v -> qualityHelper.showQualityDialog(customQualityRes));
            // 初始检查：如果右上角直链按钮已显示，隐藏画质按钮
            if (btnCloudMode.getVisibility() == View.VISIBLE) {
                btnQuality.setVisibility(View.GONE);
            }
        }
        btnBack.setOnClickListener(v -> { restoreOrientation(); finish(); });
        btnDanmu.setOnClickListener(v -> danmuManager.showSettings());
        btnLock.setOnClickListener(v -> {
            isLocked = !isLocked;
            btnLock.setImageResource(isLocked ? R.drawable.ic_lock : R.drawable.ic_unlock);
            if (isLocked) {
                topBar.setVisibility(View.INVISIBLE);
                controller.setVisibility(View.INVISIBLE);
                btnLock.setVisibility(View.INVISIBLE);
                if (topScrim != null) topScrim.setVisibility(View.INVISIBLE);
                if (bottomScrim != null) bottomScrim.setVisibility(View.INVISIBLE);
            } else {
                showCtrl(true);
                // 解锁后焦点还给视频区域
                playerView.requestFocus();
            }
        });
        btnCloseInfo.setOnClickListener(v -> toggleInfo());
        btnBrightness = findViewById(R.id.btnBrightness);
        if (btnBrightness != null) {
            btnBrightness.setOnClickListener(v -> showBrightnessDialog());
        }
        btnSkip = findViewById(R.id.btnSkip);
        if (btnSkip != null) {
            btnSkip.setOnClickListener(v -> showIntroOutroDialog());
        }
        // 应用保存的亮度和 HDR 设置
        int savedBright = getSharedPreferences("fntv_prefs", MODE_PRIVATE).getInt("video_brightness", 100);
        if (savedBright != 100) applyBrightness(savedBright);
        applyHdrMode();
        btnEpisodeList.setOnClickListener(v -> episodeManager.showPicker());
        btnNextEp.setOnClickListener(v -> episodeManager.playNext());

        cloudStreamManager = new CloudStreamManager(new CloudStreamManager.Callback() {
            @Override public String getBaseUrl() { return baseUrl; }
            @Override public String getMediaGuid() { return mediaGuid; }
            @Override public FnApiManager getApiManager() { return apiManager; }
            @Override public Context getContext() { return PlayerActivity.this; }
            @Override public SharedPreferences getPrefs() { return getSharedPreferences("fntv_prefs", MODE_PRIVATE); }
            @Override public void onStreamInfoParsed(CloudStreamManager.StreamInfo info) {
                streamBitrate = info.bitrate;
                streamVCodec = info.vCodec;
                streamVProfile = info.vProfile;
                streamVWidth = info.width;
                streamVHeight = info.height;
                streamVBitDepth = info.bitDepth;
                streamVHdr = info.vHdr;
                streamVPixFmt = info.vPixFmt;
                streamVColor = info.vColor;
                streamVFps = info.vFps;
                streamDuration = info.duration;
                streamFileSize = info.fileSize;
                streamContainer = info.container;
                streamResolution = info.resolution != null ? info.resolution : "";
                streamAudioTracks = info.audioTracks;
                streamSubtitleTracks = info.subtitleTracks;
                if (streamVCodec.isEmpty() || streamContainer.isEmpty()) {
                    probeWithMediaExtractor();
                }
            }
            @Override public void onStreamDataFailed() { PlayerActivity.this.startPlayback(); }
            @Override public void startPlayback(StreamResponse stream) {
                if (cloudStreamManager.usesPreferredDirectQuality()) {
                    PlayerActivity.this.startPlayback();
                    return;
                }
                qualityHelper.resolvePreferredQuality(stream, seekTs / 1000, (link, option) -> {
                    if (option != null) {
                        customQualityRes = option.resolution;
                        customQualityBitrate = option.bitrate;
                        customPlayLink = link;
                    }
                    PlayerActivity.this.startPlayback();
                });
            }
            @Override public String getPreferredResolution() {
                return qualityHelper.getPreferredResolution();
            }
            @Override public void onResolutionSelected(String resolution) {
                qualityHelper.setPreferredResolution(resolution);
            }
            @Override public void onTrackChanged() {
                final Format oldFmt = player != null ? player.getAudioFormat() : null;
                final int[] tries = {6};
                handler.post(new Runnable() {
                    @Override public void run() {
                        if (player == null) return;
                        Format newFmt = player.getAudioFormat();
                        if (newFmt != null && newFmt != oldFmt) {
                            updateInfo();
                        } else if (tries[0] > 0) {
                            tries[0]--;
                            handler.postDelayed(this, 500);
                        }
                    }
                });
            }
            @Override public void reloadPlayback() {
                mediaGuid = null;
                seeked = false;
                seekTs = player != null ? Math.max(0, player.getCurrentPosition()) : 0;
                loadPlayInfo();
            }
            @Override public void probeWithMediaExtractor() { PlayerActivity.this.probeWithMediaExtractor(); }
            @Override public void onCloudBtnVisibilityChanged(boolean vis) {
                // 直链/STRM 按钮显示时，隐藏画质按钮
                if (btnQuality != null) {
                    btnQuality.setVisibility(vis ? View.GONE : View.VISIBLE);
                }
            }
            @Override public void runOnUiThread(Runnable r) { PlayerActivity.this.runOnUiThread(r); }
        }, btnCloudMode, getSharedPreferences("fntv_prefs", MODE_PRIVATE));
        cloudStreamManager.initFromPrefs();
        cloudStreamManager.setPlayer(player);

        // 顶部栏焦点链
        btnCloudMode.setNextFocusLeftId(btnBack.getId());
        btnCloudMode.setNextFocusDownId(btnLock.getId());
        btnBack.setNextFocusRightId(btnCloudMode.getId());
        btnBack.setNextFocusDownId(btnDanmu.getId());
        btnDanmu.setNextFocusUpId(btnBack.getId());
        btnLock.setNextFocusUpId(btnCloudMode.getId());

        // 音轨/字幕选择按钮
        Button btnAudioTrack = findViewById(R.id.btnAudioTrack);
        Button btnSubtitleTrack = findViewById(R.id.btnSubtitleTrack);
        btnHdrToggle = findViewById(R.id.btnHdrToggle);
        if (btnAudioTrack != null) {
            btnAudioTrack.setOnClickListener(v -> cloudStreamManager.showAudioTrackDialog(PlayerActivity.this));
        }
        if (btnSubtitleTrack != null) {
            btnSubtitleTrack.setOnClickListener(v -> cloudStreamManager.showSubtitleTrackDialog(PlayerActivity.this));
        }
        btnSubtitleStyle = findViewById(R.id.btnSubtitleStyle);
        if (btnSubtitleStyle != null) {
            btnSubtitleStyle.setOnClickListener(v -> showSubtitleStyleDialog());
        }
        if (btnHdrToggle != null) {
            btnHdrToggle.setOnClickListener(v -> toggleHdr());
            updateHdrButtonText();
        }

        setupFocusAutoHide();

        seekBar.setOnSeekBarChangeListener(new SeekBar.OnSeekBarChangeListener() {
            @Override public void onProgressChanged(SeekBar sb, int p, boolean fromUser) {
                if (fromUser && player != null) {
                    // 立即更新 UI（时间显示）
                    tvTime.setText(FormatUtils.fmt(p) + " / " + FormatUtils.fmt(player.getDuration()));
                    if (tvSeekOverlay.getVisibility() == View.VISIBLE) {
                        tvSeekOverlay.setText(FormatUtils.fmt(p) + " / " + FormatUtils.fmt(player.getDuration()));
                    }
                    // 防抖：停止操作 1s 后才真正 seek，避免按住时大量请求
                    if (seekCommitR != null) handler.removeCallbacks(seekCommitR);
                    pendingSeekMs = p;
                    seekCommitR = () -> {
                        if (player != null) {
                            player.seekTo(p);
                            if (danmuManager != null) danmuManager.onSeekTo(p);
                        }
                        pendingSeekMs = -1;
                    };
                    handler.postDelayed(seekCommitR, 1000);
                }
            }
            @Override public void onStartTrackingTouch(SeekBar sb) {}
            @Override public void onStopTrackingTouch(SeekBar sb) {
                // 触摸松开时立即执行最后的 seek
                pendingSeekMs = -1;
                if (seekCommitR != null) handler.removeCallbacks(seekCommitR);
                if (player != null && sb.getProgress() >= 0) {
                    player.seekTo(sb.getProgress());
                    if (danmuManager != null) danmuManager.onSeekTo(sb.getProgress());
                }
            }
        });

        showCtrl(true);
        loadPlayInfo();
        hideSystemUi();

        // 控制栏隐藏时的进度时间浮层
        tvSeekOverlay = new TextView(this);
        tvSeekOverlay.setLayoutParams(new FrameLayout.LayoutParams(
                ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT));
        ((FrameLayout.LayoutParams) tvSeekOverlay.getLayoutParams()).gravity = Gravity.BOTTOM | Gravity.CENTER_HORIZONTAL;
        tvSeekOverlay.setPadding(32, 16, 32, 16);
        tvSeekOverlay.setTextColor(Color.WHITE);
        tvSeekOverlay.setTextSize(22);
        tvSeekOverlay.setBackgroundColor(0x88000000);
        tvSeekOverlay.setVisibility(View.GONE);
        FrameLayout contentFrame = (FrameLayout) findViewById(android.R.id.content);
        contentFrame.addView(tvSeekOverlay);

        // 手势反馈层：亮度/音量胶囊、快进预览卡片 + 底部进度条
        View gestureRoot = LayoutInflater.from(this).inflate(
                R.layout.view_gesture_overlay, contentFrame, false);
        contentFrame.addView(gestureRoot);
        gestureOverlay = gestureRoot;
        gesturePill = gestureRoot.findViewById(R.id.gesturePill);
        gesturePillIcon = gestureRoot.findViewById(R.id.gesturePillIcon);
        gesturePillBar = gestureRoot.findViewById(R.id.gesturePillBar);
        gestureSeekGroup = gestureRoot.findViewById(R.id.gestureSeekGroup);
        gestureSeekTime = gestureRoot.findViewById(R.id.gestureSeekTime);
        gestureSeekBar = gestureRoot.findViewById(R.id.gestureSeekBar);

        // 初始焦点给视频区域，始终由 playerView 持有焦点
        playerView.setFocusable(true);
        playerView.requestFocus();
    }

    private void initPlayer() {
        // 强制最高刷新率（Android 11+）
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) {
            Window win = getWindow();
            if (win != null) {
                WindowManager.LayoutParams lp = win.getAttributes();
                Display.Mode[] modes = getWindowManager().getDefaultDisplay().getSupportedModes();
                float maxRefresh = 60f;
                for (Display.Mode m : modes) {
                    if (m.getRefreshRate() > maxRefresh) maxRefresh = m.getRefreshRate();
                }
                lp.preferredDisplayModeId = 0;
                for (Display.Mode m : modes) {
                    if (m.getRefreshRate() == maxRefresh) {
                        lp.preferredDisplayModeId = m.getModeId();
                        break;
                    }
                }
                win.setAttributes(lp);
            }
        }
        DefaultRenderersFactory rf = new DefaultRenderersFactory(this);
        if (legacyTranscode) {
            rf.setExtensionRendererMode(DefaultRenderersFactory.EXTENSION_RENDERER_MODE_PREFER);
            rf.setMediaCodecSelector((mimeType, secure, tunneling) -> {
                List<MediaCodecInfo> decoders = MediaCodecSelector.DEFAULT.getDecoderInfos(mimeType, secure, tunneling);
                boolean video = com.google.android.exoplayer2.util.MimeTypes.isVideo(mimeType);
                List<MediaCodecInfo> compatibleDecoders = new ArrayList<>();
                for (MediaCodecInfo decoder : decoders) {
                    boolean googleSoftware = decoder.name.toLowerCase(java.util.Locale.ROOT)
                            .startsWith("omx.google.");
                    if ((video && !googleSoftware) || (!video && googleSoftware)) {
                        compatibleDecoders.add(decoder);
                    }
                }
                return video && compatibleDecoders.isEmpty() ? decoders : compatibleDecoders;
            });
        } else if ("software".equals(getSharedPreferences("fntv_prefs", MODE_PRIVATE).getString("decoder_mode", "hardware"))) {
            rf.setExtensionRendererMode(DefaultRenderersFactory.EXTENSION_RENDERER_MODE_PREFER);
        } else {
            rf.setExtensionRendererMode(DefaultRenderersFactory.EXTENSION_RENDERER_MODE_ON);
        }
        player = new SimpleExoPlayer.Builder(this, rf)
                .setTrackSelector(new DefaultTrackSelector(this))
                .setLoadControl(createLoadControl())
                .build();
        playerView.setPlayer(player);
        playerView.setUseController(false);
        playerView.setShutterBackgroundColor(Color.TRANSPARENT);
        playerView.setKeepScreenOn(true);
        // 字幕样式：白色文字，透明背景，黑色描边
        com.google.android.exoplayer2.ui.CaptionStyleCompat captionStyle =
                new com.google.android.exoplayer2.ui.CaptionStyleCompat(
                        Color.WHITE,                    // 前景色
                        Color.TRANSPARENT,              // 背景色（透明）
                        Color.TRANSPARENT,              // 窗口色（透明）
                        com.google.android.exoplayer2.ui.CaptionStyleCompat.EDGE_TYPE_OUTLINE,
                        Color.BLACK,                    // 描边色
                        null                            // 字体
                );
        if (playerView.getSubtitleView() != null) {
            playerView.getSubtitleView().setStyle(captionStyle);
        }

        player.addAnalyticsListener(new com.google.android.exoplayer2.analytics.AnalyticsListener() {
            @Override
            public void onVideoDecoderInitialized(EventTime eventTime, String decoderName,
                                                  long initializedTimestampMs) {
                actualVideoDecoder = decoderName;
                Log.d(TAG, "视频解码器: " + decoderName);
            }

            @Override
            public void onAudioDecoderInitialized(EventTime eventTime, String decoderName,
                                                  long initializedTimestampMs) {
                actualAudioDecoder = decoderName;
                Log.d(TAG, "音频解码器: " + decoderName);
            }
        });

        player.addListener(new Player.Listener() {
            @Override public void onPlaybackStateChanged(int s) {
                tvBuffering.setVisibility(s == Player.STATE_BUFFERING ? View.VISIBLE : View.GONE);
                if (s == Player.STATE_READY) {
                    if (!seeked && seekTs > 0) { player.seekTo(seekTs); seeked = true; }
                    startSave(); updateTime();
                    if (firstReady) { saveProgress(); showCtrl(true); firstReady = false; }
                    updatePlayPauseText();
                    if (infoPanel.getVisibility() == View.VISIBLE) {
                        updateInfo();
                    }
                    if (danmuManager != null) danmuManager.onPlayerReady();
                    // HDR 检测（延时等格式就绪）
                    checkHdr();
                    // 打印音轨信息
                    com.google.android.exoplayer2.Format af2 = player.getAudioFormat();
                    if (af2 != null) {
                        Log.d(TAG, "音轨: codec=" + af2.codecs + " mime=" + af2.sampleMimeType
                                + " 采样率=" + af2.sampleRate + "Hz"
                                + " 声道=" + af2.channelCount
                                + " 码率=" + af2.bitrate);
                    } else {
                        Log.d(TAG, "音轨: 无音频信息");
                    }
                    // 片头跳过（只开始触发一次，片尾在 updateTime 实时监测）
                    if (!introSkipped && (parentGuid != null || (itemTV != null && !itemTV.isEmpty()))) {
                        SharedPreferences sp = getSharedPreferences("fntv_prefs", MODE_PRIVATE);
                        String skipId = parentGuid != null && !parentGuid.isEmpty() ? parentGuid : itemTV;
                        int introSec = sp.getInt("skip_" + skipId + "_intro", 0);
                        if (introSec > 0) {
                            int pos = (int)(player.getCurrentPosition() / 1000);
                            if (pos < introSec) { player.seekTo(introSec * 1000L); danmuManager.showDanmuStatus("跳过片头 " + introSec + "秒"); }
                            introSkipped = true;
                        }
                    }
                } else if (s == Player.STATE_ENDED) {
                    Log.d(TAG, "STATE_ENDED hasNext=" + (episodeManager != null && episodeManager.hasNext()));
                    if (episodeManager != null && episodeManager.hasNext()) {
                        episodeManager.playNext();
                    }
                } else {
                    stopSave();
                    if (danmuManager != null) danmuManager.onPlayerPause();
                }
            }
            int retryCount = 0;
            private boolean swDecoderTried = false;
            @Override public void onPlayerError(PlaybackException e) {
                // 打印完整错误链
                StringBuilder sb2 = new StringBuilder("播放错误: " + e.getMessage());
                Throwable tc = e;
                while (tc != null) {
                    sb2.append("\n  ").append(tc.getClass().getSimpleName()).append(": ").append(tc.getMessage());
                    tc = tc.getCause();
                }
                Log.e(TAG, sb2.toString());
                if (legacyTranscode) {
                    Toast.makeText(PlayerActivity.this, "当前画质播放失败，可切回原画", Toast.LENGTH_LONG).show();
                    return;
                }
                // 视频/音频解码器崩溃 → 自动切软解重试
                if (!swDecoderTried && e.getMessage() != null
                        && (e.getMessage().contains("MediaCodecVideoRenderer")
                            || e.getMessage().contains("MediaCodecAudioRenderer"))) {
                    swDecoderTried = true;
                    Log.d(TAG, "硬解失败，切换到软解重试");
                    getSharedPreferences("fntv_prefs", MODE_PRIVATE)
                            .edit().putString("decoder_mode", "software").apply();
                    isHwDecode = false;
                    handler.post(() -> recreatePlayerWithSwDecoder());
                    return;
                }
                // 按响应码切换
                int code = OkHttpExoDataSource.lastResponseCode;
                if (code == 200 && !useHls && cloudStreamManager.hasDirectUrl()) {
                    useHls = true;
                    Log.d(TAG, "响应200，切换到HLS");
                    switchMediaSource(true);
                    return;
                } else if (code == 206 && useHls && cloudStreamManager.hasDirectUrl()) {
                    useHls = false;
                    Log.d(TAG, "响应206，切换到渐进式");
                    switchMediaSource(false);
                    return;
                } else if (cloudStreamManager.hasDirectUrl() && useHls) {
                    // 非200/206时按渐进式重试
                    useHls = false;
                    Log.d(TAG, "非200/206响应码(" + code + ")，切换到渐进式");
                    switchMediaSource(false);
                    return;
                }
                if (retryCount < 5 && player != null) {
                    retryCount++;
                    handler.postDelayed(() -> {
                        if (player != null) {
                            player.prepare();
                            player.setPlayWhenReady(true);
                        }
                    }, 2000 * retryCount);
                }
            }
            @Override public void onCues(java.util.List<com.google.android.exoplayer2.text.Cue> cues) {
                if (subtitleMerge != null) {
                    subtitleMerge.onNewCues(cues);
                }
                if (cues != null && TAG.equals("Player")) {
                    Log.d(TAG, "字幕Cues数量: " + cues.size());
                    for (int i = 0; i < cues.size(); i++) {
                        com.google.android.exoplayer2.text.Cue c = cues.get(i);
                        Log.d(TAG, "  Cue[" + i + "] text=" + c.text
                                + " position=" + c.position
                                + " line=" + c.line);
                    }
                }
            }
        });


    }

    private void loadPlayInfo() {
        playInfoFailed = false;
        hdrNotified = false;
        qualityHelper.onMediaChanged();
        cloudStreamManager.resetForMediaLoad();
        customQualityRes = "";
        customQualityBitrate = 0;
        customPlayLink = "";
        if (btnQuality != null) {
            btnQuality.setEnabled(false);
        }
        if (playInfoCall != null) {
            playInfoCall.cancel();
        }
        Map<String, String> b = new HashMap<>(); b.put("item_guid", itemGuid);
        Log.d(TAG, "play/info 请求: " + new com.google.gson.Gson().toJson(b));
        playInfoCall = apiManager.getApi().getPlayInfo(b);
        playInfoCall.enqueue(new retrofit2.Callback<ApiResponse<PlayInfoResponse>>() {
            @Override public void onResponse(retrofit2.Call<ApiResponse<PlayInfoResponse>> call,
                                             retrofit2.Response<ApiResponse<PlayInfoResponse>> r) {
                if (call != playInfoCall || isFinishing() || isDestroyed()) {
                    return;
                }
                if (r.isSuccessful() && r.body() != null && r.body().code == 0 && r.body().data != null) {
                    PlayInfoResponse info = r.body().data;
                    mediaGuid = info.mediaGuid; videoGuid = info.videoGuid; audioGuid = info.audioGuid;
                    if (info.guid != null && !info.guid.isEmpty()) itemGuid = info.guid;
                    if (info.parentGuid != null && !info.parentGuid.isEmpty()) parentGuid = info.parentGuid;
                    Log.d(TAG, "play/info 返回: type=" + info.getClass().getSimpleName()
                            + " guid=" + info.guid
                            + " mediaGuid=" + info.mediaGuid
                            + " audioGuid='" + info.audioGuid + "'"
                            + " videoGuid=" + info.videoGuid
                            + " subtitleGuid=" + info.subtitleGuid
                            + " raw=" + new com.google.gson.Gson().toJson(info));
                    // 从 intent 的 parent_guid 兜底（详情页传递的）
                    if (parentGuid == null || parentGuid.isEmpty()) {
                        parentGuid = getIntent().getStringExtra("parent_guid");
                    }
                    subtitleGuid = info.subtitleGuid != null ? info.subtitleGuid : "_no_display_";
                    if (info.item != null && info.item.tvTitle != null) itemTV = info.item.tvTitle;
                    if (info.item != null) itemTitle = info.item.title;
                    if (info.item != null && info.item.seasonNumber > 0) seasonNumber = info.item.seasonNumber;
                    if (info.item != null) getIntent().putExtra("episode_number", info.item.episodeNumber);
                    int epNum = info.item != null ? info.item.episodeNumber : 0;
                    String matchName = itemTV != null && !itemTV.isEmpty() ? itemTV : itemTitle;
                    if (matchName != null && !matchName.isEmpty() && epNum > 0) {
                        matchName = matchName + " S" + String.format("%02d", seasonNumber) + "E" + String.format("%02d", epNum);
                    }
                    if (danmuManager != null) danmuManager.loadDanmu(matchName, itemGuid);
                    if (info.item != null && info.item.mediaStream != null
                            && info.item.mediaStream.resolutions != null
                            && !info.item.mediaStream.resolutions.isEmpty())
                        resolution = info.item.mediaStream.resolutions.get(0);

                    // 直播频道：直接从 live_channels 取第一个流地址播放
                    if (info.liveChannels != null && !info.liveChannels.isEmpty()) {
                        String liveUrl = info.liveChannels.get(0).path;
                        Log.d(TAG, "直播频道播放地址: " + liveUrl);
                        playLiveStream(liveUrl);
                        tvTitle.setText(itemTitle != null ? itemTitle : "直播");
                        return;
                    }

                    if (mediaGuid == null || mediaGuid.isEmpty()) {
                        showPlayInfoRetry(call);
                        return;
                    }
                    updateTitle();
                    loadWorkQuality(call, info);
                } else {
                    showPlayInfoRetry(call);
                }
            }
            @Override public void onFailure(retrofit2.Call<ApiResponse<PlayInfoResponse>> call, Throwable t) {
                showPlayInfoRetry(call);
            }
        });
    }

    private void loadWorkQuality(retrofit2.Call<ApiResponse<PlayInfoResponse>> call, PlayInfoResponse info) {
        if (qualityHelper.hasWorkPreferenceKey()) {
            cloudStreamManager.fetchDirectLink(mediaGuid);
            return;
        }
        String workGuid = getIntent().getStringExtra(EXTRA_QUALITY_WORK_GUID);
        if (workGuid != null && !workGuid.isEmpty()) {
            startWithWorkQuality(call, workGuid);
            return;
        }
        boolean episode = "Episode".equalsIgnoreCase(info.type)
                || getIntent().getIntExtra("episode_number", 0) > 0;
        if (!episode) {
            startWithWorkQuality(call, itemGuid);
            return;
        }
        if (parentGuid == null || parentGuid.isEmpty()) {
            MediaRepository.get().itemParent(itemGuid, new MediaRepository.DataCallback<String>() {
                @Override public void onData(String parent) {
                    loadSeriesQuality(call, parent);
                }

                @Override public void onError(String message) {
                    startWithWorkQuality(call, null);
                }
            });
            return;
        }
        loadSeriesQuality(call, parentGuid);
    }

    // 从首页直接进入单集时，通过季的详情找到与剧集详情页相同的剧 ID。
    private void loadSeriesQuality(retrofit2.Call<ApiResponse<PlayInfoResponse>> call, String episodeParent) {
        if (call != playInfoCall || isFinishing() || isDestroyed()) {
            return;
        }
        if (episodeParent == null || episodeParent.isEmpty()) {
            startWithWorkQuality(call, null);
            return;
        }
        MediaRepository.get().item(episodeParent, new MediaRepository.DataCallback<ItemDetail>() {
            @Override public void onData(ItemDetail parent) {
                boolean season = "Season".equalsIgnoreCase(parent.type) || "TVSeason".equalsIgnoreCase(parent.type);
                String seriesGuid = season ? parent.parentGuid : episodeParent;
                startWithWorkQuality(call, seriesGuid == null || seriesGuid.isEmpty() ? episodeParent : seriesGuid);
            }

            @Override public void onError(String message) {
                startWithWorkQuality(call, episodeParent);
            }
        });
    }

    private void startWithWorkQuality(retrofit2.Call<ApiResponse<PlayInfoResponse>> call, String workGuid) {
        if (call != playInfoCall || isFinishing() || isDestroyed()) {
            return;
        }
        if (workGuid != null && !workGuid.isEmpty()) {
            qualityHelper.bindWork(baseUrl, workGuid);
        }
        cloudStreamManager.fetchDirectLink(mediaGuid);
    }

    private void showPlayInfoRetry(retrofit2.Call<ApiResponse<PlayInfoResponse>> call) {
        if (call != playInfoCall || isFinishing() || isDestroyed()) {
            return;
        }
        playInfoFailed = true;
        showCtrl(true);
        com.fntv.app.ui.CardDialog.message(this, "无法加载播放信息", "请重试当前视频。",
                "重试", () -> {
                    if (playInfoFailed && call == playInfoCall) {
                        loadPlayInfo();
                    }
                }, "关闭", null);
    }

    /** 开始播放（加载到 ExoPlayer） */
    private void startPlayback() {
        if (mediaGuid == null) return;
        // 页面已经销毁/正在退出时，直链回调可能才到，此时不要再重建播放器
        if (isFinishing() || isDestroyed()) return;
        if (player == null) initPlayer();
        if (player == null) return;
        cloudStreamManager.setPlayer(player);
        if (btnQuality != null) {
            btnQuality.setEnabled(true);
        }
        preparePlayback(getPlaybackConfig(), 0);
        Log.d(TAG, "startPlayback: parentGuid=" + parentGuid + " episodeLoaded=" + (episodeManager != null && episodeManager.isLoaded()) + " loadingEp=" + (episodeManager != null && episodeManager.isLoading()));
        if (parentGuid != null && !parentGuid.isEmpty() && episodeManager != null
                && !episodeManager.isLoaded() && !episodeManager.isLoading()) {
            episodeManager.loadList(parentGuid);
        }
    }

    private CloudStreamManager.PlaybackConfig getPlaybackConfig() {
        if (customPlayLink.isEmpty()) {
            return cloudStreamManager.getPlaybackConfig(baseUrl, mediaGuid);
        }
        String url = baseUrl + customPlayLink;
        return new CloudStreamManager.PlaybackConfig(url, url.contains(".m3u8"), 0);
    }

    private void preserveSubtitleVisibility() {
        if (player != null) {
            disableTextOnSourceChange = !player.getCurrentTracks().isTypeSelected(C.TRACK_TYPE_TEXT);
        }
    }

    private void preparePlayback(CloudStreamManager.PlaybackConfig cfg, long positionMs) {
        boolean legacyTranscodeSource = Build.VERSION.SDK_INT == Build.VERSION_CODES.KITKAT
                && !customPlayLink.isEmpty();
        if (legacyTranscodeSource != legacyTranscode) {
            playerView.setPlayer(null);
            player.release();
            legacyTranscode = legacyTranscodeSource;
            actualAudioDecoder = "";
            actualVideoDecoder = "";
            initPlayer();
            cloudStreamManager.setPlayer(player);
        } else if (Build.VERSION.SDK_INT < Build.VERSION_CODES.LOLLIPOP
                && player.getPlaybackState() != Player.STATE_IDLE) {
            player.stop();
        }
        if (disableTextOnSourceChange != null) {
            player.setTrackSelectionParameters(player.getTrackSelectionParameters().buildUpon()
                    .setTrackTypeDisabled(C.TRACK_TYPE_TEXT, disableTextOnSourceChange)
                    .build());
            if (disableTextOnSourceChange && subtitleMerge != null) {
                subtitleMerge.onNewCues(java.util.Collections.emptyList());
            }
            disableTextOnSourceChange = null;
        }
        OkHttpExoDataSource.resetLoadedBytes();
        OkHttpExoDataSource.setChunkedMode(cfg.chunkedModeSize);
        useHls = cfg.hls;
        savedPlaybackUrl = cfg.url;
        // 转码链接沿用服务端的字幕处理。原画仍可切换本集的外挂字幕。
        savedPlaybackUsesExternalSubtitles = customPlayLink.isEmpty();
        player.setMediaSource(buildMediaSource(cfg.url, useHls, savedPlaybackUsesExternalSubtitles), positionMs);
        Log.d(TAG, useHls ? "播放器: HLS" : "播放器: 渐进式");
        player.prepare();
        player.setPlayWhenReady(true);
    }

    private com.google.android.exoplayer2.source.MediaSource buildMediaSource(
            String url, boolean hls, boolean useExternalSubtitles) {
        com.google.android.exoplayer2.upstream.DataSource.Factory factory =
                () -> new OkHttpExoDataSource(apiManager.getStreamClient());
        MediaItem item = MediaItem.fromUri(url);
        com.google.android.exoplayer2.source.MediaSource videoSource = hls
                ? new com.google.android.exoplayer2.source.hls.HlsMediaSource.Factory(factory).createMediaSource(item)
                : new com.google.android.exoplayer2.source.ProgressiveMediaSource.Factory(factory, new DefaultExtractorsFactory())
                        .createMediaSource(item);
        return useExternalSubtitles ? cloudStreamManager.withExternalSubtitles(videoSource) : videoSource;
    }

    /** 直播频道播放（直接用 live_channels 返回的地址） */
    private void playLiveStream(String url) {
        if (player == null) return;
        OkHttpExoDataSource.resetLoadedBytes();
        savedPlaybackUrl = url;
        savedPlaybackUsesExternalSubtitles = false;
        useHls = url.contains(".m3u8");
        com.google.android.exoplayer2.upstream.DataSource.Factory f = () -> new OkHttpExoDataSource(apiManager.getStreamClient());
        if (useHls) {
            player.setMediaSource(new com.google.android.exoplayer2.source.hls.HlsMediaSource.Factory(f).createMediaSource(MediaItem.fromUri(url)));
            Log.d(TAG, "直播: HLS");
        } else {
            player.setMediaSource(new com.google.android.exoplayer2.source.ProgressiveMediaSource.Factory(f, new DefaultExtractorsFactory()).createMediaSource(MediaItem.fromUri(url)));
            Log.d(TAG, "直播: 渐进式");
        }
        player.prepare();
        player.setPlayWhenReady(true);
    }

    /** 硬解失败后切到软解，重新创建播放器 */
    private void recreatePlayerWithSwDecoder() {
        if (player != null) {
            player.stop();
            player.release();
            player = null;
        }
        // 重新创建播放器（只允许 Google 软件解码器）
        DefaultRenderersFactory rf2 = new DefaultRenderersFactory(this) {
            @Override
            protected void buildVideoRenderers(Context context, int extensionRendererMode,
                                                com.google.android.exoplayer2.mediacodec.MediaCodecSelector mediaCodecSelector,
                                                boolean enableDecoderFallback, android.os.Handler eventHandler,
                                                com.google.android.exoplayer2.video.VideoRendererEventListener eventListener,
                                                long allowedVideoJoiningTimeMs, java.util.ArrayList<Renderer> out) {
                // 只保留 omx.google. 开头的软件解码器
                com.google.android.exoplayer2.mediacodec.MediaCodecSelector googleOnly = new com.google.android.exoplayer2.mediacodec.MediaCodecSelector() {
                    @Override
                    public java.util.List<com.google.android.exoplayer2.mediacodec.MediaCodecInfo> getDecoderInfos(
                            String mimeType, boolean requiresSecureDecoder, boolean requiresTunnelingDecoder)
                            throws com.google.android.exoplayer2.mediacodec.MediaCodecUtil.DecoderQueryException {
                        java.util.List<com.google.android.exoplayer2.mediacodec.MediaCodecInfo> all = com.google.android.exoplayer2.mediacodec.MediaCodecSelector.DEFAULT
                                .getDecoderInfos(mimeType, requiresSecureDecoder, requiresTunnelingDecoder);
                        java.util.List<com.google.android.exoplayer2.mediacodec.MediaCodecInfo> google = new java.util.ArrayList<>();
                        for (com.google.android.exoplayer2.mediacodec.MediaCodecInfo info : all) {
                            // omx.google.* = 旧版 Google 软解, c2.android.* = 新版 Google 软解
                            if (info.name.startsWith("omx.google.") || info.name.startsWith("c2.android.")) {
                                google.add(info);
                            }
                        }
                        return !google.isEmpty() ? google : all;
                    }
                };
                super.buildVideoRenderers(context, extensionRendererMode, googleOnly, enableDecoderFallback,
                        eventHandler, eventListener, allowedVideoJoiningTimeMs, out);
            }
        };
        rf2.setExtensionRendererMode(DefaultRenderersFactory.EXTENSION_RENDERER_MODE_PREFER);
        player = new SimpleExoPlayer.Builder(this, rf2)
                .setTrackSelector(new DefaultTrackSelector(this))
                .setLoadControl(createLoadControl())
                .build();
        cloudStreamManager.setPlayer(player);
        playerView.setPlayer(player);
        playerView.setUseController(false);
        playerView.setKeepScreenOn(true);
        // 重新挂载事件监听（错误处理等）
        player.addListener(new Player.Listener() {
            @Override public void onPlaybackStateChanged(int s) {
                tvBuffering.setVisibility(s == Player.STATE_BUFFERING ? View.VISIBLE : View.GONE);
                if (s == Player.STATE_READY) {
                    if (!seeked && seekTs > 0) { player.seekTo(seekTs); seeked = true; }
                    if (firstReady) { showCtrl(true); firstReady = false; }
                    updatePlayPauseText();
                    if (infoPanel.getVisibility() == View.VISIBLE) {
                        updateInfo();
                    }
                } else if (s == Player.STATE_ENDED) {
                    if (episodeManager != null && episodeManager.hasNext()) episodeManager.playNext();
                }
            }
            int retryCount = 0;
            private boolean swDecoderTried = false;
            @Override public void onCues(java.util.List<com.google.android.exoplayer2.text.Cue> cues) {
                if (subtitleMerge != null) subtitleMerge.onNewCues(cues);
            }
            @Override public void onPlayerError(PlaybackException e) {
                StringBuilder sb2 = new StringBuilder("播放错误(软解): " + e.getMessage());
                Throwable tc = e;
                while (tc != null) {
                    sb2.append("\n  ").append(tc.getClass().getSimpleName()).append(": ").append(tc.getMessage());
                    tc = tc.getCause();
                }
                Log.e(TAG, sb2.toString());
            }
        });
        // 重放（直播和普通视频都用 savedPlaybackUrl）
        if (savedPlaybackUrl != null) {
            useHls = savedPlaybackUrl.contains(".m3u8");
            player.setMediaSource(buildMediaSource(savedPlaybackUrl, useHls, savedPlaybackUsesExternalSubtitles));
            player.prepare();
            player.setPlayWhenReady(true);
            Log.d(TAG, "已切 Google 软解重试: " + savedPlaybackUrl);
        }
    }

    // ========== 剧集移至 EpisodeManager ==========

    // ========== 控制 ==========

    private void togglePlay() {
        if (playInfoFailed) {
            loadPlayInfo();
            return;
        }
        if (player == null) return;
        if (player.isPlaying()) {
            player.pause();
            updatePlayPauseText();
            if (danmuManager != null) danmuManager.onPlayerPause();
        } else {
            player.play();
            updatePlayPauseText();
            updateTime();
            if (danmuManager != null) danmuManager.onPlayerReady();
        }
    }

    /** 播放/暂停按钮文案（和整体设计语言一致：图标 + 文字） */
    private void updatePlayPauseText() {
        if (btnPlayPause == null) return;
        boolean playing = player != null && player.isPlaying();
        if (tvPlayPause != null) tvPlayPause.setText(playing ? "暂停" : "播放");
        if (ivPlayPause != null) {
            ivPlayPause.setImageResource(playing ? R.drawable.ic_pause : R.drawable.ic_play);
        }
    }

    private void seekRel(int ms) {
        if (player == null) return;
        long p = Math.max(0, Math.min(player.getDuration(), player.getCurrentPosition() + ms));
        player.seekTo(p);
        if (danmuManager != null) danmuManager.onSeekTo(p);
    }

    private DefaultLoadControl createLoadControl() {
        return new DefaultLoadControl.Builder()
                .setBufferDurationsMs(
                        bufferTimeMs,   // MIN_BUFFER_MS
                        bufferTimeMs,   // MAX_BUFFER_MS
                        2500,           // BUFFER_FOR_PLAYBACK_MS
                        5000            // BUFFER_FOR_PLAYBACK_AFTER_REBUFFER_MS
                )
                .build();
    }

    private void cycleSpeed() {
        speedIdx = (speedIdx + 1) % speeds.length;
        float s = speeds[speedIdx];
        btnSpeed.setText((s == (int)s ? String.valueOf((int)s) : String.valueOf(s)) + "x");
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.M) player.setPlaybackSpeed(s);
        if (danmuManager != null) danmuView.setPlaybackSpeed(s);
    }

    private void cycleRatio() {
        ratioIdx = (ratioIdx + 1) % RATIO_MODES.length;
        btnRatio.setText(RATIO_LABELS[ratioIdx]);
        if (playerView != null) {
            playerView.setResizeMode(RATIO_MODES[ratioIdx]);
            // 拉伸/缩放时把字幕上移，避免被裁切；同时叠加用户设置的位置/大小
            applySubtitleStyle();
        }
    }

    /** 读取并应用用户保存的字幕位置与大小 */
    private void applySubtitleStyle() {
        SharedPreferences p = getSharedPreferences("fntv_prefs", MODE_PRIVATE);
        applySubtitleStyle(clampSubtitlePosition(
                        p.getInt(Prefs.SUBTITLE_POSITION, 2)),
                clampSubtitleSize(p.getInt(Prefs.SUBTITLE_SIZE, 100)));
    }

    private void applySubtitleStyle(int positionPct, int sizePct) {
        float positionFraction = clampSubtitlePosition(positionPct) / 100f;
        float sizeScale = clampSubtitleSize(sizePct) / 100f;
        if (subtitleMerge != null) {
            subtitleMerge.setStyle(positionFraction, sizeScale);
        }
        if (playerView != null && playerView.getSubtitleView() != null) {
            SubtitleView sv = playerView.getSubtitleView();
            // 图形字幕（PGS/DVB 等）走原版 SubtitleView，字号与位置同步生效
            sv.setFractionalTextSize(SubtitleView.DEFAULT_TEXT_SIZE_FRACTION * sizeScale);
            ViewGroup.LayoutParams raw = sv.getLayoutParams();
            if (raw instanceof ViewGroup.MarginLayoutParams) {
                ViewGroup.MarginLayoutParams lp = (ViewGroup.MarginLayoutParams) raw;
                int height = playerView.getHeight() > 0
                        ? playerView.getHeight()
                        : getResources().getDisplayMetrics().heightPixels;
                int positionPx = Math.round(height * positionFraction);
                int ratioPad = RATIO_MODES[ratioIdx] == 0 ? 0 : Ui.dp(this, 55);
                lp.bottomMargin = positionPx + ratioPad;
                sv.setLayoutParams(lp);
            }
        }
    }

    private static int clampSubtitlePosition(int value) {
        return Math.max(0, Math.min(45, value));
    }

    private static int clampSubtitleSize(int value) {
        return Math.max(50, Math.min(200, value));
    }

    /** 播放页字幕设置：位置（距底部百分比）与字号大小，支持遥控器方向键调整 */
    private void showSubtitleStyleDialog() {
        SharedPreferences p = getSharedPreferences("fntv_prefs", MODE_PRIVATE);
        final int origPos = clampSubtitlePosition(p.getInt(Prefs.SUBTITLE_POSITION, 2));
        final int origSize = clampSubtitleSize(p.getInt(Prefs.SUBTITLE_SIZE, 100));

        final android.app.Dialog dialog = new android.app.Dialog(this,
                android.R.style.Theme_DeviceDefault_Dialog_NoActionBar);
        dialog.setContentView(R.layout.dialog_subtitle_style);
        Window window = dialog.getWindow();
        if (window != null) {
            window.setBackgroundDrawable(new android.graphics.drawable.ColorDrawable(0));
            int dialogW = Math.min(getResources().getDisplayMetrics().widthPixels - Ui.dp(this, 80),
                    Ui.dp(this, 480));
            window.setLayout(Math.max(Ui.dp(this, 280), dialogW),
                    ViewGroup.LayoutParams.WRAP_CONTENT);
        }

        ViewGroup posBox = dialog.findViewById(R.id.sub_pos);
        ViewGroup sizeBox = dialog.findViewById(R.id.sub_size);
        final TextView posLabel = posBox != null ? posBox.findViewById(R.id.dm_label) : null;
        final TextView sizeLabel = sizeBox != null ? sizeBox.findViewById(R.id.dm_label) : null;
        final SeekBar posSb = posBox != null ? posBox.findViewById(R.id.dm_seekbar) : null;
        final SeekBar sizeSb = sizeBox != null ? sizeBox.findViewById(R.id.dm_seekbar) : null;
        final FrameLayout previewBox = dialog.findViewById(R.id.sub_preview_box);
        final TextView previewText = dialog.findViewById(R.id.sub_preview_text);

        final boolean[] ready = {false};
        if (posLabel != null) posLabel.setText("字幕位置  距底部 " + origPos + "%");
        if (sizeLabel != null) sizeLabel.setText("字幕大小  " + origSize + "%");
        if (posSb != null) {
            posSb.setMax(45);
            posSb.setProgress(origPos);
            posSb.setKeyProgressIncrement(1);
            posSb.setBackgroundResource(R.drawable.seekbar_bg_focus);
        }
        if (sizeSb != null) {
            sizeSb.setMax(150);
            sizeSb.setProgress(origSize - 50);
            sizeSb.setKeyProgressIncrement(5);
            sizeSb.setBackgroundResource(R.drawable.seekbar_bg_focus);
        }

        // 弹窗内实时预览：位置按预览框高度比例移动，大小按百分比缩放
        final Runnable updatePreview = () -> {
            if (previewBox == null || previewText == null) return;
            int pos = posSb != null ? clampSubtitlePosition(posSb.getProgress()) : origPos;
            int size = sizeSb != null ? clampSubtitleSize(sizeSb.getProgress() + 50) : origSize;
            int boxH = previewBox.getHeight();
            if (boxH <= 0) boxH = Ui.dp(this, 118);
            ViewGroup.LayoutParams raw = previewText.getLayoutParams();
            if (raw instanceof FrameLayout.LayoutParams) {
                FrameLayout.LayoutParams lp = (FrameLayout.LayoutParams) raw;
                int bottom = Math.round(boxH * pos / 100f);
                if (lp.bottomMargin != bottom) {
                    lp.bottomMargin = bottom;
                    previewText.setLayoutParams(lp);
                }
            }
            previewText.setTextSize(13f * (size / 100f));
        };
        if (previewBox != null) {
            previewBox.addOnLayoutChangeListener((v, l, t, r, b, ol, ot, or, ob) -> updatePreview.run());
        }

        final Runnable applyFromSliders = () -> {
            if (!ready[0]) return;
            int pos = posSb != null ? clampSubtitlePosition(posSb.getProgress()) : origPos;
            int size = sizeSb != null ? clampSubtitleSize(sizeSb.getProgress() + 50) : origSize;
            applySubtitleStyle(pos, size);
            updatePreview.run();
        };

        if (posSb != null) {
            posSb.setOnSeekBarChangeListener(new SeekBar.OnSeekBarChangeListener() {
                @Override public void onProgressChanged(SeekBar sb, int v, boolean fromUser) {
                    if (posLabel != null) posLabel.setText("字幕位置  距底部 " + v + "%");
                    applyFromSliders.run();
                }
                @Override public void onStartTrackingTouch(SeekBar sb) { }
                @Override public void onStopTrackingTouch(SeekBar sb) { }
            });
            // 遥控器左右键：每次 1%
            posSb.setOnKeyListener((v, keyCode, event) -> {
                if (event.getAction() == KeyEvent.ACTION_DOWN
                        && (keyCode == KeyEvent.KEYCODE_DPAD_LEFT || keyCode == KeyEvent.KEYCODE_DPAD_RIGHT)) {
                    int step = keyCode == KeyEvent.KEYCODE_DPAD_LEFT ? -1 : 1;
                    int next = Math.max(0, Math.min(posSb.getMax(), posSb.getProgress() + step));
                    if (next != posSb.getProgress()) posSb.setProgress(next);
                    return true;
                }
                return false;
            });
        }
        if (sizeSb != null) {
            sizeSb.setOnSeekBarChangeListener(new SeekBar.OnSeekBarChangeListener() {
                @Override public void onProgressChanged(SeekBar sb, int v, boolean fromUser) {
                    int real = v + 50;
                    if (sizeLabel != null) sizeLabel.setText("字幕大小  " + real + "%");
                    applyFromSliders.run();
                }
                @Override public void onStartTrackingTouch(SeekBar sb) { }
                @Override public void onStopTrackingTouch(SeekBar sb) { }
            });
            // 遥控器左右键：每次 5%
            sizeSb.setOnKeyListener((v, keyCode, event) -> {
                if (event.getAction() == KeyEvent.ACTION_DOWN
                        && (keyCode == KeyEvent.KEYCODE_DPAD_LEFT || keyCode == KeyEvent.KEYCODE_DPAD_RIGHT)) {
                    int step = keyCode == KeyEvent.KEYCODE_DPAD_LEFT ? -5 : 5;
                    int next = Math.max(0, Math.min(sizeSb.getMax(), sizeSb.getProgress() + step));
                    if (next != sizeSb.getProgress()) sizeSb.setProgress(next);
                    return true;
                }
                return false;
            });
        }
        ready[0] = true;

        final Button reset = dialog.findViewById(R.id.sub_reset);
        final Button cancel = dialog.findViewById(R.id.sub_cancel);
        final Button ok = dialog.findViewById(R.id.sub_ok);
        PlayerDialog.styleButton(reset, false);
        PlayerDialog.styleButton(cancel, false);
        PlayerDialog.styleButton(ok, true);

        if (reset != null) reset.setOnClickListener(v -> {
            if (posSb != null) posSb.setProgress(2);
            if (sizeSb != null) sizeSb.setProgress(50);
            applySubtitleStyle(2, 100);
            updatePreview.run();
        });
        if (cancel != null) cancel.setOnClickListener(v -> dialog.dismiss());
        final boolean[] committed = {false};
        if (ok != null) ok.setOnClickListener(v -> {
            int pos = posSb != null ? clampSubtitlePosition(posSb.getProgress()) : origPos;
            int size = sizeSb != null ? clampSubtitleSize(sizeSb.getProgress() + 50) : origSize;
            committed[0] = true;
            p.edit().putInt(Prefs.SUBTITLE_POSITION, pos)
                    .putInt(Prefs.SUBTITLE_SIZE, size).apply();
            applySubtitleStyle(pos, size);
            dialog.dismiss();
        });

        dialog.setOnDismissListener(d -> {
            if (!committed[0]) {
                // 取消/返回：恢复打开弹窗前的设置
                applySubtitleStyle(origPos, origSize);
            }
            if (!isFinishing() && !isDestroyed() && btnSubtitleStyle != null) {
                showCtrl(true);
                btnSubtitleStyle.postDelayed(btnSubtitleStyle::requestFocus, 50);
            }
        });

        // 遥控器焦点：位置滑条 ↔ 大小滑条 ↔ 底部按钮
        if (posSb != null) {
            posSb.setNextFocusUpId(posSb.getId());
            if (sizeSb != null) posSb.setNextFocusDownId(sizeSb.getId());
        }
        if (sizeSb != null) {
            if (posSb != null) sizeSb.setNextFocusUpId(posSb.getId());
            sizeSb.setNextFocusDownId(R.id.sub_ok);
        }
        View[] buttons = {reset, cancel, ok};
        for (View b : buttons) {
            if (b != null && sizeSb != null) b.setNextFocusUpId(sizeSb.getId());
        }

        dialog.show();
        if (previewBox != null) previewBox.post(updatePreview);
        if (posSb != null) posSb.post(posSb::requestFocus);
        else if (sizeSb != null) sizeSb.post(sizeSb::requestFocus);
        else if (ok != null) ok.post(ok::requestFocus);
    }

    private void checkHdr() {
        handler.postDelayed(() -> {
            if (player == null) return;
            Log.d(TAG, "HDR检查: isHdr=" + isHdrVideo()
                    + " streamVHdr=" + streamVHdr
                    + " color=" + streamVColor);
            // 统一用 applyHdrMode 处理开/关（切剧集、重缓冲时也会正确切换 colorMode）
            applyHdrMode();
            updateHdrButtonText();
        }, 1500);
    }

    private boolean deviceSupportsHdr() {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.N) {
            Display.HdrCapabilities caps = getWindowManager()
                    .getDefaultDisplay().getHdrCapabilities();
            if (caps != null) {
                for (int type : caps.getSupportedHdrTypes()) {
                    if (type == Display.HdrCapabilities.HDR_TYPE_HDR10
                            || type == Display.HdrCapabilities.HDR_TYPE_DOLBY_VISION) {
                        return true;
                    }
                }
            }
        }
        return false;
    }


    private void showIntroOutroDialog() {
        SharedPreferences p = getSharedPreferences("fntv_prefs", MODE_PRIVATE);
        String skipId = parentGuid != null && !parentGuid.isEmpty() ? parentGuid : itemTV;
        String key = "skip_" + skipId;
        int defIntro = p.getInt(key + "_intro", 0);
        int defOutro = p.getInt(key + "_outro", 0);

        final android.app.Dialog dialog = new android.app.Dialog(this, android.R.style.Theme_DeviceDefault_Dialog_NoActionBar);
        dialog.setContentView(R.layout.dialog_skip);
        dialog.getWindow().setBackgroundDrawable(new android.graphics.drawable.ColorDrawable(0));
        int dialogW = Math.min(getResources().getDisplayMetrics().widthPixels - Ui.dp(this, 80),
                Ui.dp(this, 480));
        dialog.getWindow().setLayout(Math.max(Ui.dp(this, 260), dialogW),
                ViewGroup.LayoutParams.WRAP_CONTENT);

        // 标题
        TextView tvTitle = dialog.findViewById(R.id.tv_skip_title);
        if (tvTitle != null) tvTitle.setText((itemTV != null ? itemTV : "当前视频") + " - 跳过设置");

        // 片头滑条
        final TextView introLabel = dialog.findViewById(R.id.dm_label);
        final SeekBar introSb = dialog.findViewById(R.id.dm_seekbar);
        // 片尾滑条（第二个 include 的 ID 是 dm_outro，里面的子控件 ID 相同）
        final TextView outroLabel = ((ViewGroup)dialog.findViewById(R.id.dm_outro)).findViewById(R.id.dm_label);
        final SeekBar outroSb = ((ViewGroup)dialog.findViewById(R.id.dm_outro)).findViewById(R.id.dm_seekbar);

        if (introLabel != null) introLabel.setText("跳过片头: " + defIntro + "秒");
        if (outroLabel != null) outroLabel.setText("跳过片尾: " + defOutro + "秒");

        if (introSb != null) {
            introSb.setMax(600);
            introSb.setProgress(defIntro);
            introSb.setKeyProgressIncrement(1);
            introSb.setOnSeekBarChangeListener(new SeekBar.OnSeekBarChangeListener() {
                @Override public void onProgressChanged(SeekBar sb, int v, boolean u) {
                    if (introLabel != null) introLabel.setText("跳过片头: " + v + "秒");
                }
                @Override public void onStartTrackingTouch(SeekBar s) {}
                @Override public void onStopTrackingTouch(SeekBar s) {}
            });
        }
        if (outroSb != null) {
            outroSb.setMax(600);
            outroSb.setProgress(defOutro);
            outroSb.setKeyProgressIncrement(1);
            outroSb.setOnSeekBarChangeListener(new SeekBar.OnSeekBarChangeListener() {
                @Override public void onProgressChanged(SeekBar sb, int v, boolean u) {
                    if (outroLabel != null) outroLabel.setText("跳过片尾: " + v + "秒");
                }
                @Override public void onStartTrackingTouch(SeekBar s) {}
                @Override public void onStopTrackingTouch(SeekBar s) {}
            });
        }

        Button reset = dialog.findViewById(R.id.dm_reset);
        Button cancel = dialog.findViewById(R.id.dm_cancel);
        Button ok = dialog.findViewById(R.id.dm_ok);
        PlayerDialog.styleButton(reset, false);
        PlayerDialog.styleButton(cancel, false);
        PlayerDialog.styleButton(ok, true);

        if (reset != null) reset.setOnClickListener(v -> { if (introSb != null) introSb.setProgress(0); if (outroSb != null) outroSb.setProgress(0); });
        if (cancel != null) cancel.setOnClickListener(v -> dialog.dismiss());
        if (ok != null) ok.setOnClickListener(v -> {
            if (introSb != null) p.edit().putInt(key + "_intro", introSb.getProgress()).apply();
            if (outroSb != null) p.edit().putInt(key + "_outro", outroSb.getProgress()).apply();
            dialog.dismiss();
        });
        dialog.show();
    }

    private void switchMediaSource(boolean toHls) {
        if (player == null || !cloudStreamManager.hasDirectUrl()) return;
        OkHttpExoDataSource.resetLoadedBytes();
        handler.post(() -> {
            String u = cloudStreamManager.getCloudDirectUrl();
            com.google.android.exoplayer2.source.MediaSource ms =
                    buildMediaSource(u, toHls, savedPlaybackUsesExternalSubtitles);
            player.stop();
            player.setMediaSource(ms);
            player.prepare();
            player.setPlayWhenReady(true);
        });
    }

    private void showBrightnessDialog() {
        SharedPreferences p = getSharedPreferences("fntv_prefs", MODE_PRIVATE);
        int brightness = p.getInt("video_brightness", 100);
        if (brightness > 100) brightness = 100;
        final android.app.Dialog dialog = new android.app.Dialog(this, android.R.style.Theme_DeviceDefault_Dialog_NoActionBar);
        dialog.setContentView(R.layout.dialog_brightness);
        dialog.getWindow().setBackgroundDrawable(new android.graphics.drawable.ColorDrawable(0xDD1A1A1A));

        final TextView label = dialog.findViewById(R.id.dm_label);
        final SeekBar sb = dialog.findViewById(R.id.dm_seekbar);
        final Button cancel = dialog.findViewById(R.id.dm_cancel);
        final Button ok = dialog.findViewById(R.id.dm_ok);
        final Button reset = dialog.findViewById(R.id.dm_reset);
        PlayerDialog.styleButton(cancel, false);
        PlayerDialog.styleButton(ok, true);
        PlayerDialog.styleButton(reset, false);

        if (label != null) label.setText("亮度: " + (brightness - 100) + "%");
        if (sb != null) {
            sb.setMax(200);
            sb.setProgress(brightness);
            sb.setKeyProgressIncrement(5);
            sb.setOnSeekBarChangeListener(new SeekBar.OnSeekBarChangeListener() {
                @Override public void onProgressChanged(SeekBar seek, int val, boolean fromUser) {
                    int adj = val - 100;
                    if (label != null) label.setText("亮度: " + (adj > 0 ? "+" : "") + adj + "%");
                    if (fromUser) applyBrightness(val);
                }
                @Override public void onStartTrackingTouch(SeekBar s) {}
                @Override public void onStopTrackingTouch(SeekBar s) {}
            });
        }
        if (reset != null) reset.setOnClickListener(v -> { if (sb != null) { sb.setProgress(100); applyBrightness(100); if (label != null) label.setText("亮度: 0%"); } });
        if (cancel != null) cancel.setOnClickListener(v -> dialog.dismiss());
        if (ok != null) ok.setOnClickListener(v -> {
            if (sb != null) p.edit().putInt("video_brightness", sb.getProgress()).apply();
            dialog.dismiss();
        });
        dialog.show();
    }

    /** 切换 HDR 开关 */
    private void toggleHdr() {
        SharedPreferences prefs = getSharedPreferences("fntv_prefs", MODE_PRIVATE);
        boolean wasEnabled = prefs.getBoolean("hdr_enabled", false);
        prefs.edit().putBoolean("hdr_enabled", !wasEnabled).apply();
        applyHdrMode();
        updateHdrButtonText();
    }

    /** 更新 HDR 按钮文字 */
    private void updateHdrButtonText() {
        if (btnHdrToggle == null) return;
        boolean enabled = getSharedPreferences("fntv_prefs", MODE_PRIVATE).getBoolean("hdr_enabled", false);
        boolean videoHdr = isHdrVideo();
        if (videoHdr) {
            btnHdrToggle.setText(enabled ? "HDR:开" : "HDR:关");
            btnHdrToggle.setTextColor(enabled ? 0xFF81C784 : 0xFFE57373);
        } else {
            btnHdrToggle.setText("HDR");
            btnHdrToggle.setTextColor(0xFF808080);
        }
    }

    private void applyHdrMode() {
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.O) return;
        boolean enabled = getSharedPreferences("fntv_prefs", MODE_PRIVATE).getBoolean("hdr_enabled", false);
        boolean videoHdr = isHdrVideo();
        Log.d(TAG, "applyHdrMode: enabled=" + enabled + " videoHdr=" + videoHdr);
        if (enabled && videoHdr) {
            getWindow().setColorMode(ActivityInfo.COLOR_MODE_HDR);
            danmuManager.showDanmuStatus("HDR 已开启");
        } else {
            getWindow().setColorMode(ActivityInfo.COLOR_MODE_DEFAULT);
            if (videoHdr) danmuManager.showDanmuStatus("HDR 已关闭");
        }
    }

    private boolean isHdrVideo() {
        Format vf = player != null ? player.getVideoFormat() : null;
        if (vf != null && vf.colorInfo != null) {
            int cs = vf.colorInfo.colorSpace;
            int ct = vf.colorInfo.colorTransfer;
            if (cs >= 6 && (ct == 7 || ct == 16 || ct == 18)) return true;
        }
        // streamVHdr（杜比视界）→ 仅在设备支持 Dolby Vision 时算 HDR
        if (streamVHdr) {
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.N) {
                android.view.Display.HdrCapabilities caps = getWindowManager()
                        .getDefaultDisplay().getHdrCapabilities();
                if (caps != null) {
                    for (int type : caps.getSupportedHdrTypes()) {
                        if (type == android.view.Display.HdrCapabilities.HDR_TYPE_DOLBY_VISION) return true;
                    }
                }
            }
            return false;
        }
        return !streamVColor.isEmpty() && (streamVColor.contains("bt2020") || streamVColor.contains("2020"));
    }

    /** 调节屏幕亮度（仅当前 Activity），val 0~200，100=系统默认 */
    private void applyBrightness(int val) {
        android.view.WindowManager.LayoutParams lp = getWindow().getAttributes();
        if (val == 100) {
            lp.screenBrightness = -1f; // 恢复系统默认
        } else {
            float f = val / 100f;
            f = Math.max(0.01f, Math.min(1.0f, f));
            lp.screenBrightness = f;
        }
        getWindow().setAttributes(lp);
    }

    /** 当前实际画面亮度（0.01~1）；窗口跟随系统时读取系统亮度作为手势起点 */
    private float currentBrightnessFraction() {
        WindowManager.LayoutParams lp = getWindow().getAttributes();
        if (lp.screenBrightness >= 0f) {
            return Math.max(0.01f, Math.min(1f, lp.screenBrightness));
        }
        try {
            int sys = Settings.System.getInt(getContentResolver(),
                    Settings.System.SCREEN_BRIGHTNESS, 128);
            return Math.max(0.01f, Math.min(1f, sys / 255f));
        } catch (Exception e) {
            return 0.5f;
        }
    }

    /** 直接设置窗口亮度比例（手势拖动过程中实时预览，不改动系统设置） */
    private void setWindowBrightnessFraction(float fraction) {
        WindowManager.LayoutParams lp = getWindow().getAttributes();
        lp.screenBrightness = Math.max(0.01f, Math.min(1f, fraction));
        getWindow().setAttributes(lp);
    }

    private void toggleInfo() {
        infoVis = !infoVis;
        infoPanel.setVisibility(infoVis ? View.VISIBLE : View.GONE);
        if (infoVis) {
            // 信息面板打开时，禁止焦点跳到其他控件
            ((ViewGroup) controller).setDescendantFocusability(ViewGroup.FOCUS_BLOCK_DESCENDANTS);
            ((ViewGroup) topBar).setDescendantFocusability(ViewGroup.FOCUS_BLOCK_DESCENDANTS);
            // 信息面板内焦点全方向循环（防止方向键逃出面板）
            View btnAudioTrack = findViewById(R.id.btnAudioTrack);
            View btnSubtitleTrack = findViewById(R.id.btnSubtitleTrack);
            View btnStyle = findViewById(R.id.btnSubtitleStyle);
            View btnHdr = findViewById(R.id.btnHdrToggle);
            View[] chips = {btnAudioTrack, btnSubtitleTrack, btnStyle, btnHdr};
            int firstChipId = btnCloseInfo.getId();
            int lastChipId = btnCloseInfo.getId();
            for (int i = 0; i < chips.length; i++) {
                View chip = chips[i];
                if (chip == null) continue;
                int leftId = btnCloseInfo.getId();
                for (int j = i - 1; j >= 0; j--) {
                    if (chips[j] != null) { leftId = chips[j].getId(); break; }
                }
                int rightId = btnCloseInfo.getId();
                for (int j = i + 1; j < chips.length; j++) {
                    if (chips[j] != null) { rightId = chips[j].getId(); break; }
                }
                chip.setNextFocusUpId(btnCloseInfo.getId());
                chip.setNextFocusDownId(btnCloseInfo.getId());
                chip.setNextFocusLeftId(leftId);
                chip.setNextFocusRightId(rightId);
                if (firstChipId == btnCloseInfo.getId()) firstChipId = chip.getId();
                lastChipId = chip.getId();
            }
            btnCloseInfo.setNextFocusUpId(firstChipId);
            btnCloseInfo.setNextFocusDownId(firstChipId);
            btnCloseInfo.setNextFocusLeftId(lastChipId);
            btnCloseInfo.setNextFocusRightId(firstChipId);
            updateInfo();
            handler.removeCallbacks(infoRefreshR);
            handler.postDelayed(infoRefreshR, 1000);
            btnCloseInfo.post(() -> btnCloseInfo.requestFocus());
        } else {
            handler.removeCallbacks(infoRefreshR);
            // 关闭时恢复焦点导航
            ((ViewGroup) controller).setDescendantFocusability(ViewGroup.FOCUS_AFTER_DESCENDANTS);
            ((ViewGroup) topBar).setDescendantFocusability(ViewGroup.FOCUS_AFTER_DESCENDANTS);
            // 确保控制栏可见，否则焦点无法设置到按钮上；焦点回到暂停按钮
            showCtrl(true);
            btnPlayPause.postDelayed(() -> btnPlayPause.requestFocus(), 50);
        }
    }

    private void updateTitle() {
        int epNum = getIntent().getIntExtra("episode_number", 0);
        String epName = itemTitle != null ? itemTitle : "";
        StringBuilder sb = new StringBuilder();
        if (itemTV != null && !itemTV.isEmpty()) {
            sb.append(itemTV);
            if (epNum > 0) sb.append(" 第").append(epNum).append("集");
            if (epName != null && !epName.isEmpty() && !epName.equals(itemTV)) {
                sb.append(" ").append(epName);
            }
        } else {
            sb.append(epName);
        }
        tvTitle.setText(sb.toString().trim());
    }

    private void showCtrl(boolean show) {
        if (show && isLocked) {
            btnLock.setVisibility(View.VISIBLE);
            return;
        }
        ctrlVis = show;
        controller.setVisibility(show ? View.VISIBLE : View.INVISIBLE);
        topBar.setVisibility(show ? View.VISIBLE : View.INVISIBLE);
        btnLock.setVisibility(show ? View.VISIBLE : View.INVISIBLE);
        btnDanmu.setVisibility(show ? View.VISIBLE : View.INVISIBLE);
        // 上下渐变遮罩跟随控制栏一起显示/隐藏，避免隐藏后画面上下发黑
        if (topScrim != null) topScrim.setVisibility(show ? View.VISIBLE : View.INVISIBLE);
        if (bottomScrim != null) bottomScrim.setVisibility(show ? View.VISIBLE : View.INVISIBLE);
        if (show) {
            updateTitle();
            resetHideTimer();
        }
        else hideSystemUi();
    }
    private void resetHideTimer() {
        handler.removeCallbacks(hideC);
        handler.postDelayed(hideC, 5000);
    }
    private final Runnable hideC = () -> {
        // 焦点在控制器按钮上时推迟隐藏，infoPanel/顶栏/无焦点时正常隐藏
        if (controller.hasFocus() || btnDanmu.hasFocus() || btnLock.hasFocus()
                || btnCloudMode.hasFocus() || btnBrightness.hasFocus() || btnSkip.hasFocus()
                || btnInfo.hasFocus() || btnBack.hasFocus()
                || (btnHdrToggle != null && btnHdrToggle.hasFocus())
                || (btnSubtitleStyle != null && btnSubtitleStyle.hasFocus())
                || (btnQuality != null && btnQuality.hasFocus())) {
            resetHideTimer();
            return;
        }
        showCtrl(false);
    };

    private void setupFocusAutoHide() {
        View.OnFocusChangeListener l = (v, hasFocus) -> {
            if (hasFocus) resetHideTimer();
        };
        btnPlayPause.setOnFocusChangeListener(l);
        btnRewind.setOnFocusChangeListener(l);
        btnForward.setOnFocusChangeListener(l);
        btnSpeed.setOnFocusChangeListener(l);
        btnRatio.setOnFocusChangeListener(l);
        btnInfo.setOnFocusChangeListener(l);
        if (btnQuality != null) btnQuality.setOnFocusChangeListener(l);
        btnEpisodeList.setOnFocusChangeListener(l);
        btnNextEp.setOnFocusChangeListener(l);
        btnBack.setOnFocusChangeListener(l);
        btnDanmu.setOnFocusChangeListener(l);
        btnLock.setOnFocusChangeListener(l);
        btnCloudMode.setOnFocusChangeListener(l);
        if (btnBrightness != null) btnBrightness.setOnFocusChangeListener(l);
        if (btnSkip != null) btnSkip.setOnFocusChangeListener(l);
        View btnAudioTrack = findViewById(R.id.btnAudioTrack);
        View btnSubtitleTrack = findViewById(R.id.btnSubtitleTrack);
        if (btnAudioTrack != null) btnAudioTrack.setOnFocusChangeListener(l);
        if (btnSubtitleTrack != null) btnSubtitleTrack.setOnFocusChangeListener(l);
        if (btnSubtitleStyle != null) btnSubtitleStyle.setOnFocusChangeListener(l);
        if (btnHdrToggle != null) btnHdrToggle.setOnFocusChangeListener(l);
        btnCloseInfo.setOnFocusChangeListener(l);
        infoPanel.setOnFocusChangeListener(l);
    };

    private void updateTime() {
        if (player == null) return;
        long cur = player.getCurrentPosition(), dur = player.getDuration();
        seekBar.setMax((int) Math.max(dur, 1));
        seekBar.setKeyProgressIncrement(5000); // 方向键每次 5 秒
        // 防抖期间不覆盖 UI，避免抽搐（tvTime 和 seekBar 进度由 onProgressChanged 控制）
        if (pendingSeekMs < 0) {
            tvTime.setText(FormatUtils.fmt(cur) + " / " + FormatUtils.fmt(dur));
            seekBar.setProgress((int) cur);
        }
        // 显示缓冲进度（灰色条）
        long buffered = player.getBufferedPosition();
        seekBar.setSecondaryProgress((int) buffered);
        if (danmuManager != null) danmuManager.setPlayTime(cur);
        // 实时监测片尾位置
        if (!outroSkipped && dur > 0) {
            SharedPreferences sp = getSharedPreferences("fntv_prefs", MODE_PRIVATE);
            String sid = parentGuid != null && !parentGuid.isEmpty() ? parentGuid : (itemTV != null ? itemTV : null);
            if (sid != null) {
                int outroSec = sp.getInt("skip_" + sid + "_outro", 0);
                if (outroSec > 0) Log.d(TAG, "片尾检测: cur=" + (cur/1000) + "s dur=" + (dur/1000) + "s 阈值=" + (dur/1000 - outroSec) + "s");
                if (outroSec > 0 && cur / 1000 > dur / 1000 - outroSec) {
                    outroSkipped = true;
                    danmuManager.showDanmuStatus("检测到片尾");
                    if (episodeManager != null && episodeManager.hasNext()) {
                        final retrofit2.Call<ApiResponse<PlayInfoResponse>> currentPlayInfo = playInfoCall;
                        handler.postDelayed(() -> {
                            if (currentPlayInfo == playInfoCall) {
                                episodeManager.playNext();
                            }
                        }, 1000);
                    }
                }
            }
        }
        handler.postDelayed(timeR, 200);
    }
    private final Runnable timeR = () -> {
        if (player != null) {
            int state = player.getPlaybackState();
            if (player.isPlaying() || state == Player.STATE_BUFFERING || state == Player.STATE_READY) {
                updateTime();
            }
        }
    };

    private void probeWithMediaExtractor() {
        if (mediaGuid == null || baseUrl == null) return;
        final String url = baseUrl + "/v/api/v1/media/range/" + mediaGuid;
        new Thread(() -> {
            try {
                android.media.MediaExtractor ex = new android.media.MediaExtractor();
                try {
                    ex.setDataSource(url);
                    for (int i = 0; i < ex.getTrackCount(); i++) {
                        android.media.MediaFormat mf = ex.getTrackFormat(i);
                        String mime = mf.getString(android.media.MediaFormat.KEY_MIME);
                        if (mime == null) continue;
                        if (mime.startsWith("video/")) {
                            if (streamVWidth <= 0) streamVWidth = mf.containsKey(android.media.MediaFormat.KEY_WIDTH) ? mf.getInteger(android.media.MediaFormat.KEY_WIDTH) : 0;
                            if (streamVHeight <= 0) streamVHeight = mf.containsKey(android.media.MediaFormat.KEY_HEIGHT) ? mf.getInteger(android.media.MediaFormat.KEY_HEIGHT) : 0;
                            if (streamBitrate <= 0) streamBitrate = mf.containsKey(android.media.MediaFormat.KEY_BIT_RATE) ? mf.getInteger(android.media.MediaFormat.KEY_BIT_RATE) : 0;
                            if (streamVCodec.isEmpty()) streamVCodec = mime.replace("video/", "");
                        }
                    }
                } finally { ex.release(); }
            } catch (Exception e) {
                Log.w(TAG, "MediaExtractor 失败: " + e.getMessage());
            }
        }).start();
    }

    private void updateInfo() {
        if (player == null) return;
        Format vf = player.getVideoFormat();
        Format af = player.getAudioFormat();

        // 视频（左列）
        StringBuilder v = new StringBuilder();
        v.append("── 视频 ──\n");
        String codec = FormatUtils.fmtVideoCodec(streamVCodec.isEmpty() ? (vf != null ? vf.codecs : null) : streamVCodec);
        v.append("编码 ").append(codec).append("\n");
        // 优先用 ExoPlayer 实际解码的格式（切换画质后自动更新）
        int w = vf != null && vf.width > 0 ? vf.width : streamVWidth;
        int h = vf != null && vf.height > 0 ? vf.height : streamVHeight;
        if (w > 0 && h > 0) v.append("分辨率 ").append(w).append("×").append(h).append("\n");
        float fps = 0;
        if (!streamVFps.isEmpty()) { try { fps = Float.parseFloat(streamVFps.replaceAll("[^0-9.]", "")); } catch (Exception ignored) {} }
        if (fps <= 0 && vf != null) fps = vf.frameRate;
        if (fps > 0) v.append("帧率 ").append(String.format("%.3f fps", fps)).append("\n");
        if (vf != null && vf.bitrate > 0) v.append("码率 ").append(FormatUtils.formatBitrate(vf.bitrate)).append("\n");
        else if (streamBitrate > 0) v.append("码率 ").append(FormatUtils.formatBitrate(streamBitrate)).append("\n");
        if (streamVBitDepth > 0) v.append("色深 ").append(streamVBitDepth).append("bit\n");
        if (streamVHdr || (vf != null && vf.colorInfo != null)) v.append("HDR10\n");
        v.append("解码 ").append(actualVideoDecoder.isEmpty() ? (isHwDecode ? "硬解" : "软解") : actualVideoDecoder);
        infoText.setText(v.toString());

        // 音频（右列）
        StringBuilder a = new StringBuilder();
        a.append("── 音频 ──\n");
        if (af != null) {
            String ac = FormatUtils.fmtAudioCodec(af.codecs != null ? af.codecs : af.sampleMimeType);
            a.append("编码 ").append(ac).append("\n");
            int ch = af.channelCount;
            a.append("声道 ").append(ch > 0 ? (ch == 8 ? "7.1" : ch == 6 ? "5.1" : ch + "ch") : "?").append("\n");
            a.append("采样 ").append(af.sampleRate > 0 ? af.sampleRate + "Hz" : "?").append("\n");
            if (af.bitrate > 0) a.append("码率 ").append(af.bitrate/1000).append("kbps\n");
            a.append("解码 ").append(actualAudioDecoder.isEmpty() ? (isHwDecode ? "硬解" : "软解") : actualAudioDecoder);
            // 显示用户选择的音轨（如有）
            String selAudio = cloudStreamManager != null ? cloudStreamManager.getLastAudioTrackLabel() : "";
            if (!selAudio.isEmpty() && !selAudio.equals("默认")) {
                a.append("\n已选 ").append(selAudio);
            }
        } else {
            a.append("无音轨\n");
        }
        if (infoTextAudio != null) infoTextAudio.setText(a.toString());

        // 额外信息（字幕、音轨、时长）
        StringBuilder x = new StringBuilder();
        // 额外音轨
        if (streamAudioTracks != null && streamAudioTracks.size() > 1) {
            for (int i = 1; i < streamAudioTracks.size(); i++) {
                StreamResponse.AudioStreamInfo asi = streamAudioTracks.get(i);
                String an = FormatUtils.fmtAudioCodec(asi.codecName);
                String al = asi.language != null && !asi.language.isEmpty() ? asi.language : "";
                String ach = asi.channels > 0 ? (asi.channels == 8 ? "7.1" : asi.channels == 6 ? "5.1" : asi.channels + "ch") : "?";
                String ab = asi.bps > 0 ? " " + FormatUtils.formatBitrate(asi.bps) : "";
                x.append("音轨").append(i + 1).append(" ").append(an);
                if (!al.isEmpty()) x.append(" ").append(al);
                x.append(" ").append(ach).append(ab).append("  ");
            }
        }
        // 字幕
        if (streamSubtitleTracks != null && !streamSubtitleTracks.isEmpty()) {
            if (x.length() > 0) x.append("\n");
            x.append("字幕 ");
            for (int i = 0; i < streamSubtitleTracks.size(); i++) {
                StreamResponse.SubtitleStreamInfo sub = streamSubtitleTracks.get(i);
                if (i > 0) x.append("  ");
                String sf = sub.codecName != null ? sub.codecName.toUpperCase() : "?";
                String lang = sub.language != null && !sub.language.isEmpty() ? sub.language : "?";
                String def = sub.isDefault != 0 ? "[默认]" : "";
                x.append(sf).append(" ").append(lang).append(def);
            }
        }
        // 时长
        long durMs = player.getDuration();
        if (durMs > 0) {
            if (x.length() > 0) x.append("\n");
            x.append("时长 ").append(FormatUtils.fmtTime((int)(durMs/1000)));
        }
        // 已下载/缓存数据量 与 总数据量
        long loadedBytes = OkHttpExoDataSource.getLoadedBytes();
        long totalBytes = streamFileSize;
        if (totalBytes <= 0 && !useHls) totalBytes = OkHttpExoDataSource.lastTotalLength;
        if (x.length() > 0) x.append("\n");
        x.append("已缓存 ").append(loadedBytes > 0 ? FormatUtils.fmtSize(loadedBytes) : "0 KB");
        x.append(" / ");
        if (totalBytes > 0) {
            x.append(FormatUtils.fmtSize(totalBytes)).append(" (")
                    .append(Math.min(100, loadedBytes * 100 / totalBytes)).append("%)");
        } else {
            x.append("未知");
        }
        if (infoTextExtra != null) infoTextExtra.setText(x.toString());
    }

    // ========== 弹幕全部移至 DanmuManager ==========

    // ========== 进度保存 ==========

    private void startSave() { handler.removeCallbacks(saveR); handler.postDelayed(saveR, 10000); }
    private void stopSave() { handler.removeCallbacks(saveR); }
    private final Runnable saveR = new Runnable() {
        @Override public void run() { saveProgress(); handler.postDelayed(this, 15000); }
    };

    private void saveProgress() {
        if (player == null || mediaGuid == null || player.getPlaybackState() != Player.STATE_READY) {
            return;
        }
        long p = player.getCurrentPosition(); if (p <= 0) return;
        long ts = p / 1000;
        Map<String, Object> r = new HashMap<>();
        r.put("item_guid", itemGuid); r.put("media_guid", mediaGuid);
        r.put("video_guid", videoGuid != null ? videoGuid : "");
        r.put("audio_guid", audioGuid != null ? audioGuid : "");
        r.put("subtitle_guid", subtitleGuid != null ? subtitleGuid : "_no_display_");
        // 非原画模式：用切换后的分辨率和码率，并记录 play_link
        if (customQualityBitrate > 0 && !customQualityRes.isEmpty()) {
            r.put("resolution", customQualityRes);
            r.put("bitrate", customQualityBitrate);
            if (!customPlayLink.isEmpty()) r.put("play_link", customPlayLink);
        } else {
            r.put("resolution", !streamResolution.isEmpty() ? streamResolution : (resolution != null ? resolution : ""));
            r.put("bitrate", streamBitrate);
        }
        r.put("ts", ts); r.put("duration", itemDuration > 0 ? itemDuration : player.getDuration()/1000);
        apiManager.setReferer(baseUrl + "/v/video/" + itemGuid + "?media_guid=" + mediaGuid);
        Log.d(TAG, "recordPlayStatus 请求: " + (r != null ? new com.google.gson.Gson().toJson(r) : "null"));
        apiManager.getApi().recordPlayStatus(r).enqueue(new retrofit2.Callback<ApiResponse<Object>>() {
            @Override public void onResponse(retrofit2.Call<ApiResponse<Object>> call, retrofit2.Response<ApiResponse<Object>> response) {
                String respBody = response.body() != null
                        ? "code=" + response.body().code + " msg='" + response.body().msg + "' data=" + response.body().data
                        : "nullBody";
                Log.d(TAG, "recordPlayStatus 响应: HTTP " + response.code() + " " + respBody
                        + " (raw: " + (response.body() != null ? new com.google.gson.Gson().toJson(response.body()) : "null") + ")");
            }
            @Override public void onFailure(retrofit2.Call<ApiResponse<Object>> call, Throwable t) {
                Log.e(TAG, "recordPlayStatus 失败: " + t.getMessage());
            }
        });
    }

    // ========== 按键 ==========

    @Override public boolean onKeyDown(int k, KeyEvent e) {
        if (isLocked) {
            if (k == KeyEvent.KEYCODE_BACK) {
                if (btnLock.hasFocus() || controller.hasFocus()) {
                    controller.clearFocus();
                    btnLock.clearFocus();
                    return true;
                }
                isLocked = false;
                btnLock.setImageResource(R.drawable.ic_unlock);
                showCtrl(true);
                btnPlayPause.postDelayed(new Runnable() { @Override public void run() { btnPlayPause.requestFocus(); } }, 50);
                return true;
            }
            if (k == KeyEvent.KEYCODE_DPAD_CENTER || k == KeyEvent.KEYCODE_ENTER) {
                isLocked = false;
                btnLock.setImageResource(R.drawable.ic_unlock);
                showCtrl(true);
                btnPlayPause.postDelayed(new Runnable() { @Override public void run() { btnPlayPause.requestFocus(); } }, 50);
                return true;
            }
            return true;
        }
        if (ctrlVis) {
            switch (k) {
                case KeyEvent.KEYCODE_BACK:
                    if (infoVis) { toggleInfo(); return true; }
                    // 有控件焦点 → 清掉，自动回退到 playerView
                    if (controller.hasFocus() || btnDanmu.hasFocus() || btnLock.hasFocus() || btnCloudMode.hasFocus() || btnBrightness.hasFocus() || btnSkip.hasFocus() || topBar.hasFocus() || btnBack.hasFocus()) {
                        topBar.clearFocus();
                        controller.clearFocus();
                        btnDanmu.clearFocus();
                        btnLock.clearFocus();
                        return true;
                    }
                    // 无按钮焦点（playerView 或其它）→ 收起控制栏
                    showCtrl(false);
                    return true;
                // LEFT/RIGHT 由 SeekBar 自身处理（已设 keyProgressIncrement=5000）
                case KeyEvent.KEYCODE_DPAD_CENTER: case KeyEvent.KEYCODE_ENTER:
                    if (seekBar.hasFocus() || btnRewind.hasFocus() || btnForward.hasFocus()
                            || btnSpeed.hasFocus() || btnRatio.hasFocus() || btnInfo.hasFocus()
                            || btnEpisodeList.hasFocus() || btnNextEp.hasFocus() || btnBrightness.hasFocus() || btnSkip.hasFocus()) {
                        return true;
                    }
                    togglePlay(); return true;
                case KeyEvent.KEYCODE_DPAD_UP:
                    // 顶栏按上→收起，其余情况交给系统焦点导航
                    if (topBar.hasFocus() || btnCloudMode.hasFocus()) {
                        showCtrl(false);
                        return true;
                    }
                    return super.onKeyDown(k, e);
                case KeyEvent.KEYCODE_INFO: case KeyEvent.KEYCODE_MENU:
                    toggleInfo(); return true;
            }
            return super.onKeyDown(k, e);
        } else {
            switch (k) {
                case KeyEvent.KEYCODE_BACK:
                    if (backPressedTime + 2000 > System.currentTimeMillis()) {
                        restoreOrientation();
                        finish();
                    } else {
                        backPressedTime = System.currentTimeMillis();
                        Toast.makeText(this, "再按一次退出播放", Toast.LENGTH_SHORT).show();
                    }
                    return true;
                case KeyEvent.KEYCODE_DPAD_CENTER: case KeyEvent.KEYCODE_ENTER:
                case KeyEvent.KEYCODE_DPAD_UP:
                    showCtrl(true);
                    btnPlayPause.postDelayed(new Runnable() { @Override public void run() { btnPlayPause.requestFocus(); } }, 50);
                    return true;
                case KeyEvent.KEYCODE_DPAD_LEFT:
                case KeyEvent.KEYCODE_DPAD_RIGHT: {
                    long step = k == KeyEvent.KEYCODE_DPAD_LEFT ? -seekStep : seekStep;
                    long cur = pendingSeekMs >= 0 ? pendingSeekMs : (player != null ? player.getCurrentPosition() : 0);
                    long dur = player != null ? player.getDuration() : 0;
                    long target = Math.max(0, Math.min(dur, cur + step));
                    // 立即更新 UI
                    String timeText = FormatUtils.fmt(target) + " / " + FormatUtils.fmt(dur);
                    tvSeekOverlay.setText(timeText);
                    tvSeekOverlay.setVisibility(View.VISIBLE);
                    tvTime.setText(timeText);
                    handler.removeCallbacks(hideSeekOverlayR);
                    handler.postDelayed(hideSeekOverlayR, 2000);
                    // 防抖：真正 seek 延迟到停止操作后
                    pendingSeekMs = target;
                    if (seekCommitR != null) handler.removeCallbacks(seekCommitR);
                    seekCommitR = () -> {
                        if (player != null) {
                            player.seekTo(target);
                            if (danmuManager != null) danmuManager.onSeekTo(target);
                        }
                        pendingSeekMs = -1;
                    };
                    handler.postDelayed(seekCommitR, 1000);
                    return true;
                }
                case KeyEvent.KEYCODE_INFO: case KeyEvent.KEYCODE_MENU:
                    toggleInfo(); return true;
            }
            return super.onKeyDown(k, e);
        }
    }

    private void hideSystemUi() {
        getWindow().getDecorView().setSystemUiVisibility(
                View.SYSTEM_UI_FLAG_FULLSCREEN | View.SYSTEM_UI_FLAG_HIDE_NAVIGATION
                        | View.SYSTEM_UI_FLAG_LAYOUT_STABLE | View.SYSTEM_UI_FLAG_LAYOUT_HIDE_NAVIGATION
                        | View.SYSTEM_UI_FLAG_LAYOUT_FULLSCREEN | View.SYSTEM_UI_FLAG_IMMERSIVE_STICKY);
    }

    private TextView tvSeekOverlay;
    private final Runnable hideSeekOverlayR = () -> { if (tvSeekOverlay != null) tvSeekOverlay.setVisibility(View.GONE); };


    private final Runnable hideGestureOverlayR = new Runnable() {
        @Override public void run() {
            if (gestureOverlay == null) return;
            final int gen = ++gestureHideGeneration;
            gestureOverlay.animate().cancel();
            gestureOverlay.animate().alpha(0f).setDuration(180).withEndAction(() -> {
                if (gen != gestureHideGeneration) return;
                if (gestureOverlay != null) {
                    gestureOverlay.setVisibility(View.GONE);
                    gestureOverlay.setAlpha(1f);
                }
                if (gesturePill != null) gesturePill.setVisibility(View.GONE);
                if (gestureSeekGroup != null) gestureSeekGroup.setVisibility(View.GONE);
                if (gestureSeekBar != null) gestureSeekBar.setVisibility(View.GONE);
                gestureUiMode = GESTURE_UI_NONE;
            }).start();
        }
    };

    private void cancelGestureOverlayHide() {
        handler.removeCallbacks(hideGestureOverlayR);
        gestureHideGeneration++;
    }

    private void scheduleGestureOverlayHide(long delayMs) {
        handler.removeCallbacks(hideGestureOverlayR);
        handler.postDelayed(hideGestureOverlayR, delayMs);
    }

    /** 手势开始：收起控制栏和旧的进度提示 */
    private void prepareGestureUi() {
        showCtrl(false);
        handler.removeCallbacks(hideSeekOverlayR);
        if (tvSeekOverlay != null) tvSeekOverlay.setVisibility(View.GONE);
        cancelGestureOverlayHide();
        if (gestureOverlay == null) return;
        gestureOverlay.animate().cancel();
        gestureOverlay.setVisibility(View.VISIBLE);
        gestureOverlay.setAlpha(1f);
        gestureUiMode = GESTURE_UI_NONE;
        if (gesturePill != null) {
            gesturePill.animate().cancel();
            gesturePill.setVisibility(View.GONE);
        }
        if (gestureSeekGroup != null) {
            gestureSeekGroup.animate().cancel();
            gestureSeekGroup.setVisibility(View.GONE);
        }
        if (gestureSeekBar != null) gestureSeekBar.setVisibility(View.GONE);
    }

    /** 亮度/音量：居中胶囊 + 图标 + 粉色进度条 */
    private void showGesturePill(int iconRes, int percent) {
        if (gestureOverlay == null || gesturePill == null) return;
        cancelGestureOverlayHide();
        gestureOverlay.animate().cancel();
        gestureOverlay.setVisibility(View.VISIBLE);
        gestureOverlay.setAlpha(1f);
        if (gestureSeekGroup != null) gestureSeekGroup.setVisibility(View.GONE);
        if (gestureSeekBar != null) gestureSeekBar.setVisibility(View.GONE);
        if (gestureUiMode != GESTURE_UI_PILL) {
            gestureUiMode = GESTURE_UI_PILL;
            gesturePill.animate().cancel();
            gesturePill.setVisibility(View.VISIBLE);
            gesturePill.setAlpha(0f);
            gesturePill.setScaleX(0.92f);
            gesturePill.setScaleY(0.92f);
            gesturePill.animate().alpha(1f).scaleX(1f).scaleY(1f).setDuration(140).start();
        }
        if (gesturePillIcon != null) gesturePillIcon.setImageResource(iconRes);
        if (gesturePillBar != null) gesturePillBar.setProgress(Math.max(0, Math.min(100, percent)));
    }

    /** 快进/快退：目标时间 + 底部蓝色进度条 */
    private void showGestureSeek(long target, long dur) {
        if (gestureOverlay == null || gestureSeekGroup == null) return;
        cancelGestureOverlayHide();
        gestureOverlay.animate().cancel();
        gestureOverlay.setVisibility(View.VISIBLE);
        gestureOverlay.setAlpha(1f);
        if (gesturePill != null) {
            gesturePill.animate().cancel();
            gesturePill.setVisibility(View.GONE);
        }
        if (gestureUiMode != GESTURE_UI_SEEK) {
            gestureUiMode = GESTURE_UI_SEEK;
            gestureSeekGroup.animate().cancel();
            gestureSeekGroup.setVisibility(View.VISIBLE);
            gestureSeekGroup.setAlpha(0f);
            gestureSeekGroup.setScaleX(0.94f);
            gestureSeekGroup.setScaleY(0.94f);
            gestureSeekGroup.animate().alpha(1f).scaleX(1f).scaleY(1f).setDuration(140).start();
            if (gestureSeekBar != null) gestureSeekBar.setVisibility(View.VISIBLE);
        }
        if (gestureSeekTime != null) {
            gestureSeekTime.setText(FormatUtils.fmt(target) + "/" + FormatUtils.fmt(dur));
        }
        if (gestureSeekBar != null) {
            int prog = dur > 0 ? (int) Math.round((double) target / dur * 1000) : 0;
            gestureSeekBar.setProgress(Math.max(0, Math.min(1000, prog)));
        }
    }

    /** 控制栏隐藏时显示进度时间浮层 */
    private void showSeekOverlay() {
        if (player == null) return;
        updateTime();
        tvSeekOverlay.setText(FormatUtils.fmt(player.getCurrentPosition()) + " / " + FormatUtils.fmt(player.getDuration()));
        tvSeekOverlay.setVisibility(View.VISIBLE);
        handler.removeCallbacks(hideSeekOverlayR);
        handler.postDelayed(hideSeekOverlayR, 2000);
    }

    private boolean isTvDevice() {
        android.app.UiModeManager uiModeManager = (android.app.UiModeManager) getSystemService(UI_MODE_SERVICE);
        return uiModeManager != null
                && uiModeManager.getCurrentModeType() == android.content.res.Configuration.UI_MODE_TYPE_TELEVISION;
    }

    @Override
    public void finish() {
        // 退出时恢复系统亮度
        try {
            android.view.WindowManager.LayoutParams lp = getWindow().getAttributes();
            lp.screenBrightness = -1f; // 恢复系统默认
            getWindow().setAttributes(lp);
        } catch (Exception ignored) {}
        super.finish();
    }

    private void restoreOrientation() {
        // 播放页在清单里已经固定为横屏，不再在运行期改方向：
        // 用户用遥控器/系统锁了竖屏时，运行期请求横屏会触发重建，播放器被释放后
        // 还在路上的直链回调会拿到 null player 而崩溃。
        if (isTvDevice()) {
            setRequestedOrientation(android.content.pm.ActivityInfo.SCREEN_ORIENTATION_LANDSCAPE);
        }
    }

    @Override protected void onPause() {
        super.onPause();
        restoreOrientation();
    }
    @Override protected void onStop() { super.onStop(); saveProgress(); if (player != null) player.setPlayWhenReady(false); }
    @Override protected void onDestroy() {
        if (playInfoCall != null) {
            playInfoCall.cancel();
        }
        saveProgress();
        super.onDestroy(); handler.removeCallbacksAndMessages(null);
        if (danmuManager != null) { danmuManager.destroy(); }
        if (player != null) { player.release(); player = null; }
    }
}


