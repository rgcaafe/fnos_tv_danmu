package com.fntv.app;

import android.app.Activity;
import android.content.Context;
import android.content.SharedPreferences;
import android.net.Uri;
import android.util.Log;
import android.view.View;
import android.view.ViewGroup;
import android.widget.Button;
import android.widget.TextView;
import android.widget.Toast;

import com.fntv.app.api.FnApiManager;
import com.fntv.app.api.model.ApiResponse;
import com.fntv.app.api.model.StreamResponse;
import com.google.android.exoplayer2.C;
import com.google.android.exoplayer2.Format;
import com.google.android.exoplayer2.MediaItem;
import com.google.android.exoplayer2.SimpleExoPlayer;
import com.google.android.exoplayer2.source.MediaSource;
import com.google.android.exoplayer2.source.MergingMediaSource;
import com.google.android.exoplayer2.source.SingleSampleMediaSource;
import com.google.android.exoplayer2.source.TrackGroup;
import com.google.android.exoplayer2.source.TrackGroupArray;
import com.google.android.exoplayer2.trackselection.DefaultTrackSelector;
import com.google.android.exoplayer2.trackselection.MappingTrackSelector;
import com.google.android.exoplayer2.util.MimeTypes;
import com.google.gson.Gson;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;

import retrofit2.Call;
import retrofit2.Response;

/** 云直链管理 — Stream API 请求、质量切换、播放模式管理 */
public class CloudStreamManager {

    public interface Callback {
        String getBaseUrl();
        String getMediaGuid();
        FnApiManager getApiManager();
        Context getContext();
        SharedPreferences getPrefs();
        void onStreamInfoParsed(StreamInfo info);
        void onStreamDataFailed();
        void startPlayback(StreamResponse stream);
        String getPreferredResolution();
        void onResolutionSelected(String resolution);
        void reloadPlayback();
        void onTrackChanged();
        void probeWithMediaExtractor();
        void onCloudBtnVisibilityChanged(boolean vis);
        void runOnUiThread(Runnable r);
    }

    /** Stream API 解析出的音视频元数据（传给 Activity 更新信息面板） */
    public static class StreamInfo {
        public int bitrate, width, height, bitDepth, duration;
        public long fileSize;
        public String vCodec, vProfile, vPixFmt, vColor, vFps, container;
        public String resolution;
        public boolean vHdr;
        public List<StreamResponse.AudioStreamInfo> audioTracks;
        public List<StreamResponse.SubtitleStreamInfo> subtitleTracks;
    }

    /** 播放配置（getPlaybackConfig 返回） */
    public static class PlaybackConfig {
        public final String url;
        public final boolean hls;
        public final int chunkedModeSize;

        public PlaybackConfig(String url, boolean hls, int chunkedModeSize) {
            this.url = url;
            this.hls = hls;
            this.chunkedModeSize = chunkedModeSize;
        }
    }

    private final Callback cb;
    private final Button btnCloudMode;
    private final SharedPreferences prefs;

    // 云直链状态
    private boolean cloudDirectMode = true;
    private String cloudDirectUrl = "";
    private boolean isStrmFile = false;
    private int qualityIndex = 1;
    private String[] qualityLabels;
    private String[] qualityUrls;
    private int qualityCount = 0;
    private int streamRequestId;
    private boolean preferredDirectQualityMatched;

    // ExoPlayer 引用（用于音轨/字幕切换，由外部注入）
    private SimpleExoPlayer player;

    // Stream API 返回的音轨/字幕信息（供对话框显示标签用）
    private List<StreamResponse.AudioStreamInfo> streamAudioTracks;
    private List<StreamResponse.SubtitleStreamInfo> streamSubtitleTracks;
    private String subtitleMediaGuid;

    // 用户最后一次选择的音轨/字幕标签（供信息面板显示）
    private String lastAudioTrackLabel = "";
    private String lastSubtitleTrackLabel = "";

    private static final String TAG = "Player";

    public CloudStreamManager(Callback cb, Button btnCloudMode, SharedPreferences prefs) {
        this.cb = cb;
        this.btnCloudMode = btnCloudMode;
        this.prefs = prefs;
    }

    // ========== 外部调用 ==========

    /** 从 SharedPreferences 恢复初始状态（onCreate 时调用） */
    public void initFromPrefs() {
        cloudDirectMode = prefs.getBoolean("cloud_direct_mode", true);
        qualityIndex = prefs.getInt("cloud_quality_index", 1);
        updateCloudBtnText();
        btnCloudMode.setOnClickListener(v -> showQualityMenu());
    }

    /** 获取当前播放配置（startPlayback 中调用） */
    public PlaybackConfig getPlaybackConfig(String baseUrl, String mediaGuid) {
        String url;
        // 0 = 不分块，全文件流式加载，适合内网大文件
        int chunkedMode = 0;
        if (!cloudDirectUrl.isEmpty()) {
            url = cloudDirectUrl;
            chunkedMode = isStrmFile ? 0 : 20 * 1024 * 1024;
            Log.d(TAG, "播放模式: 直链 " + url);
        } else if (usesDirectPlayback()) {
            url = baseUrl + "/v/api/v1/media/range/" + mediaGuid + "?direct_link_quality_index=" + qualityIndex;
            Log.d(TAG, "播放模式: 直链 (NAS代理, index=" + qualityIndex + ") " + url);
        } else {
            url = baseUrl + "/v/api/v1/media/range/" + mediaGuid;
            Log.d(TAG, "播放模式: 代理 " + url);
        }
        boolean hls = url.contains(".m3u8");
        if (!hls && !cloudDirectUrl.isEmpty()) {
            hls = isStrmFile;
            Log.d(TAG, "直链模式: isStrm=" + isStrmFile + " useHls=" + hls);
        }
        return new PlaybackConfig(url, hls, chunkedMode);
    }

    boolean usesDirectPlayback() {
        return !cloudDirectUrl.isEmpty() || (cloudDirectMode && qualityCount > 0);
    }

    boolean usesPreferredDirectQuality() {
        return usesDirectPlayback() && preferredDirectQualityMatched;
    }

    /** 获取当前直链 URL（用于 switchMediaSource 等） */
    public String getCloudDirectUrl() { return cloudDirectUrl; }

    /** 是否处于直链播放模式 */
    public boolean hasDirectUrl() { return !cloudDirectUrl.isEmpty(); }

    /** 注入 ExoPlayer 引用（用于音轨/字幕切换） */
    public void setPlayer(SimpleExoPlayer player) { this.player = player; }

    /** 获取用户最后选择的音轨标签（供信息面板展示） */
    public String getLastAudioTrackLabel() { return lastAudioTrackLabel; }
    /** 获取用户最后选择的字幕标签（供信息面板展示） */
    public String getLastSubtitleTrackLabel() { return lastSubtitleTrackLabel; }

    // ========== Stream API ==========

    /** 调用 stream API 获取直链并解析（从 loadPlayInfo 回调中调用） */
    public void fetchDirectLink(final String mediaGuid) {
        final int requestId = ++streamRequestId;
        if (mediaGuid == null) {
            cb.onStreamDataFailed();
            return;
        }
        Map<String, Object> streamReq = new HashMap<>();
        Map<String, Object> header = new HashMap<>();
        header.put("User-Agent", new String[]{"Mozilla/5.0 (Windows NT 10.0; Win64; x64) AppleWebKit/537.36"});
        streamReq.put("header", header);
        String preferred = cb.getPreferredResolution();
        // 转码画质使用与画质菜单相同的 level，确保能拿到本集的规格列表。
        int qualityLevel = preferred != null && !QualitySelectHelper.sameResolution(preferred, "")
                ? 1 : prefs.getInt("stream_quality_level", 1);
        streamReq.put("level", qualityLevel);
        streamReq.put("media_guid", mediaGuid);
        // ip = 账号的 MD5 哈希
        String account = prefs.getString("user", "video");
        try {
            java.security.MessageDigest md = java.security.MessageDigest.getInstance("MD5");
            byte[] digest = md.digest(account.getBytes("UTF-8"));
            StringBuilder sb = new StringBuilder();
            for (byte b : digest) sb.append(String.format("%02x", b & 0xff));
            streamReq.put("ip", sb.toString());
        } catch (Exception e) {
            streamReq.put("ip", "");
        }
        streamReq.put("nonce", String.valueOf(100000 + (int) (Math.random() * 900000)));
        String reqJson = new Gson().toJson(streamReq);
        Log.d(TAG, "getStream 请求体: " + reqJson);
        Log.d(TAG, "getStream 请求URL: " + cb.getBaseUrl() + "/v/api/v1/stream");

        cb.getApiManager().getApi().getStream(streamReq)
                .enqueue(new retrofit2.Callback<ApiResponse<StreamResponse>>() {
                    @Override
                    public void onResponse(Call<ApiResponse<StreamResponse>> call,
                                           Response<ApiResponse<StreamResponse>> r) {
                        if (requestId != streamRequestId) {
                            return;
                        }
                        StreamResponse sd;
                        try {
                            Log.d(TAG, "getStream resp code=" + r.code());
                            if (r.isSuccessful() && r.body() != null && r.body().code == 0
                                    && r.body().data != null) {
                                sd = r.body().data;
                                StreamInfo info = new StreamInfo();

                                // 视频流
                                if (sd.videoStream != null) {
                                    info.bitrate = sd.videoStream.bps;
                                    info.vCodec = sd.videoStream.codecName != null ? sd.videoStream.codecName : "";
                                    info.vProfile = sd.videoStream.profile != null ? sd.videoStream.profile : "";
                                    info.width = sd.videoStream.width;
                                    info.height = sd.videoStream.height;
                                    info.bitDepth = sd.videoStream.bitDepth;
                                    info.vHdr = sd.videoStream.dvProfile > 0;
                                    info.vPixFmt = sd.videoStream.pixFmt != null ? sd.videoStream.pixFmt : "";
                                    info.vColor = sd.videoStream.colorPrimaries != null ? sd.videoStream.colorPrimaries : "";
                                    String cs = sd.videoStream.colorSpace != null ? sd.videoStream.colorSpace : "";
                                    if (!info.vColor.isEmpty() && !cs.isEmpty()) info.vColor += " " + cs;
                                    info.vFps = sd.videoStream.rFrameRate != null ? sd.videoStream.rFrameRate : "";
                                    info.duration = sd.videoStream.duration;
                                }

                                // 文件信息
                                boolean isStrm = false;
                                if (sd.fileStream != null) {
                                    info.fileSize = sd.fileStream.size;
                                    String fn = sd.fileStream.fileName != null ? sd.fileStream.fileName : "";
                                    String fp = sd.fileStream.path != null ? sd.fileStream.path : "";
                                    if (fn.contains("."))
                                        info.container = fn.substring(fn.lastIndexOf('.') + 1).toLowerCase();
                                    if (info.duration <= 0) info.duration = sd.fileStream.duration;
                                    isStrm = fp.toLowerCase().endsWith(".strm") || fn.toLowerCase().endsWith(".strm");
                                }

                                updateDirectQualities(sd.directLinkQualities, isStrm);

                                // 音频/字幕流（保存本地副本供音轨切换用）
                                streamAudioTracks = sd.audioStreams;
                                streamSubtitleTracks = sd.subtitleStreams;
                                subtitleMediaGuid = mediaGuid;
                                info.audioTracks = sd.audioStreams;
                                info.subtitleTracks = sd.subtitleStreams;

                                // 取 resolution：直链优先，代理取 qualities[0]
                                if (qualityCount > 0) {
                                    info.resolution = sd.directLinkQualities.get(qualityIndex).resolution;
                                    if (sd.directLinkQualities.get(qualityIndex).bitrate > 0)
                                        info.bitrate = sd.directLinkQualities.get(qualityIndex).bitrate;
                                } else if (sd.qualities != null && !sd.qualities.isEmpty()) {
                                    info.resolution = sd.qualities.get(0).resolution;
                                    info.bitrate = sd.qualities.get(0).bitrate;
                                }
                                // 回调 Activity 更新显示信息
                                cb.onStreamInfoParsed(info);
                            } else {
                                cb.onStreamDataFailed();
                                return;
                            }
                        } catch (Exception e) {
                            Log.e(TAG, "getStream parse error", e);
                            cb.onStreamDataFailed();
                            return;
                        }
                        cb.startPlayback(sd);
                    }

                    @Override
                    public void onFailure(Call<ApiResponse<StreamResponse>> call, Throwable t) {
                        if (requestId != streamRequestId) {
                            return;
                        }
                        Log.e(TAG, "getStream onFailure: " + t.getMessage());
                        cb.onStreamDataFailed();
                    }
                });
    }

    private void updateDirectQualities(List<StreamResponse.DirectLinkQuality> qualities, boolean isStrm) {
        if (qualities == null || qualities.isEmpty()) {
            return;
        }
        qualityCount = qualities.size();
        qualityLabels = new String[qualityCount];
        isStrmFile = isStrm;
        int fallbackIndex = isStrmFile ? -1 : 0;
        if (isStrmFile) {
            qualityUrls = new String[qualityCount];
        }

        for (int i = 0; i < qualityCount; i++) {
            StreamResponse.DirectLinkQuality quality = qualities.get(i);
            qualityLabels[i] = quality.resolution != null && !quality.resolution.isEmpty()
                    ? quality.resolution : "画质" + i;
            if (isStrmFile) {
                qualityUrls[i] = quality.url != null ? quality.url.trim().replace("\\u0026", "&") : "";
                if (fallbackIndex < 0 && !qualityUrls[i].isEmpty()) {
                    fallbackIndex = i;
                }
            }
        }

        if (fallbackIndex < 0) {
            isStrmFile = false;
            qualityCount = 0;
            qualityLabels = null;
            qualityUrls = null;
            return;
        }

        String preferred = cb.getPreferredResolution();
        if (preferred != null) {
            // 不同剧集的规格可能排序不同，缺少所选规格时本集使用默认项。
            qualityIndex = fallbackIndex;
            for (int i = 0; i < qualityCount; i++) {
                if (QualitySelectHelper.sameResolution(qualities.get(i).resolution, preferred)
                        && (!isStrmFile || !qualityUrls[i].isEmpty())) {
                    qualityIndex = i;
                    preferredDirectQualityMatched = true;
                    break;
                }
            }
        } else if (qualityIndex < 0 || qualityIndex >= qualityCount
                || (isStrmFile && qualityUrls[qualityIndex].isEmpty())) {
            qualityIndex = fallbackIndex;
        }

        if (isStrmFile) {
            cloudDirectMode = true;
            cloudDirectUrl = qualityUrls[qualityIndex];
        }
        setCloudBtnVisible(true);
        updateCloudBtnText();
    }

    /** 加载飞牛已识别的同目录外挂字幕，保留原始视频流。 */
    public MediaSource withExternalSubtitles(MediaSource videoSource) {
        if (subtitleMediaGuid == null || !subtitleMediaGuid.equals(cb.getMediaGuid())
                || streamSubtitleTracks == null) {
            return videoSource;
        }
        FnApiManager apiManager = cb.getApiManager();
        SingleSampleMediaSource.Factory factory = new SingleSampleMediaSource.Factory(
                () -> new OkHttpExoDataSource(apiManager.getClient(), false))
                .setTreatLoadErrorsAsEndOfStream(true);
        List<MediaSource> sources = new ArrayList<>();
        sources.add(videoSource);
        Set<String> seen = new HashSet<>();
        for (StreamResponse.SubtitleStreamInfo track : streamSubtitleTracks) {
            if (track == null || track.isExternal != 1 || track.guid == null || track.guid.trim().isEmpty()) {
                continue;
            }
            String mimeType = externalSubtitleMimeType(track);
            if (mimeType == null || !seen.add(track.guid)) continue;
            Uri uri = Uri.parse(apiManager.getApi().downloadSubtitle(track.guid).request().url().toString());
            String label = track.title == null || track.title.trim().isEmpty() ? "外挂字幕" : "外挂 · " + track.title;
            MediaItem.SubtitleConfiguration configuration = new MediaItem.SubtitleConfiguration.Builder(uri)
                    .setId(track.guid)
                    .setLabel(label)
                    .setLanguage(track.language)
                    .setMimeType(mimeType)
                    .build();
            sources.add(factory.createMediaSource(configuration, C.TIME_UNSET));
        }
        return sources.size() == 1 ? videoSource : new MergingMediaSource(sources.toArray(new MediaSource[0]));
    }

    private static String externalSubtitleMimeType(StreamResponse.SubtitleStreamInfo track) {
        String mimeType = subtitleMimeType(track.format);
        if (mimeType == null) mimeType = subtitleMimeType(track.codecName);
        if (mimeType == null && track.title != null) {
            int dot = track.title.lastIndexOf('.');
            if (dot >= 0) mimeType = subtitleMimeType(track.title.substring(dot + 1));
        }
        return mimeType;
    }

    private static String subtitleMimeType(String value) {
        if (value == null) return null;
        switch (value.trim().toLowerCase(Locale.ROOT)) {
            case "srt":
            case ".srt":
            case "subrip":
                return MimeTypes.APPLICATION_SUBRIP;
            case "ass":
            case ".ass":
            case "ssa":
            case ".ssa":
                return MimeTypes.TEXT_SSA;
            default:
                return null;
        }
    }

    /** 重新加载（切换清晰度时调用，重置云直链状态） */
    public void resetForMediaLoad() {
        streamRequestId++;
        preferredDirectQualityMatched = false;
        subtitleMediaGuid = null;
        streamSubtitleTracks = null;
        cloudDirectUrl = "";
        isStrmFile = false;
        qualityCount = 0;
        qualityLabels = null;
        qualityUrls = null;
        setCloudBtnVisible(false);
    }

    // ========== 画质菜单 ==========

    /** 显示画质/模式切换菜单 */
    public void showQualityMenu() {
        final SharedPreferences sp = cb.getPrefs();
        final int requestId = streamRequestId;
        if (isStrmFile && qualityCount > 0 && qualityLabels != null) {
            // STRM 文件：只显示画质
            PlayerDialog.list(cb.getContext(), "画质选择", qualityLabels, qualityIndex, which -> {
                if (requestId != streamRequestId || which < 0) {
                    return;
                }
                if (which < qualityCount && !qualityUrls[which].isEmpty()) {
                    qualityIndex = which;
                    cb.onResolutionSelected(qualityLabels[which]);
                    sp.edit().putInt("cloud_quality_index", qualityIndex).apply();
                    updateCloudBtnText();
                    Toast.makeText(cb.getContext(), "切换画质：" + qualityLabels[qualityIndex], Toast.LENGTH_SHORT).show();
                    cb.runOnUiThread(() -> reloadPlayback());
                }
            });
        } else if (cloudDirectMode && qualityCount > 0 && qualityLabels != null) {
            // 直链模式：画质列表 + 切换代理
            final String[] items = new String[qualityCount + 1];
            System.arraycopy(qualityLabels, 0, items, 0, qualityCount);
            items[qualityCount] = "切换到代理模式";
            PlayerDialog.list(cb.getContext(), "播放设置", items, qualityIndex, which -> {
                if (requestId != streamRequestId || which < 0) {
                    return;
                }
                if (which < qualityCount) {
                    qualityIndex = which;
                    cb.onResolutionSelected(qualityLabels[which]);
                    sp.edit().putInt("cloud_quality_index", qualityIndex)
                            .putBoolean("cloud_direct_mode", true).apply();
                    updateCloudBtnText();
                    Toast.makeText(cb.getContext(), "切换画质：" + qualityLabels[qualityIndex], Toast.LENGTH_SHORT).show();
                    cb.runOnUiThread(() -> reloadPlayback());
                } else {
                    cloudDirectMode = false;
                    sp.edit().putBoolean("cloud_direct_mode", false).apply();
                    updateCloudBtnText();
                    Toast.makeText(cb.getContext(), "已切换为代理模式", Toast.LENGTH_SHORT).show();
                    cb.runOnUiThread(() -> reloadPlayback());
                }
            });
        } else {
            // 代理模式：切换到直链
            PlayerDialog.list(cb.getContext(), "播放设置",
                    new String[]{"切换到直链模式"}, -1, which -> {
                        if (requestId != streamRequestId) {
                            return;
                        }
                        cloudDirectMode = true;
                        sp.edit().putBoolean("cloud_direct_mode", true).apply();
                        updateCloudBtnText();
                        Toast.makeText(cb.getContext(), "已切换为直链模式", Toast.LENGTH_SHORT).show();
                        cb.runOnUiThread(() -> reloadPlayback());
                    });
        }
    }

    // ========== UI 按钮 ==========

    public void setCloudBtnVisible(boolean vis) {
        btnCloudMode.setVisibility(vis ? View.VISIBLE : View.GONE);
        cb.onCloudBtnVisibilityChanged(vis);
    }

    public void updateCloudBtnText() {
        String mode = isStrmFile ? "STRM" : (cloudDirectMode ? "直链" : "代理");
        String ql = qualityCount > 0 && qualityIndex < qualityCount && qualityLabels != null
                ? qualityLabels[qualityIndex] : "";
        btnCloudMode.setText(ql.isEmpty() ? mode : mode + "/" + ql);
        btnCloudMode.setTextColor(isStrmFile || cloudDirectMode ? 0xFF81C784 : 0xFFFFB74D);
    }

    // ========== 音轨/字幕选择 ==========

    /** 显示音轨选择弹窗（匹配弹幕设置的美化风格） */
    public void showAudioTrackDialog(Activity activity) {
        if (player == null) return;
        DefaultTrackSelector selector = (DefaultTrackSelector) player.getTrackSelector();
        MappingTrackSelector.MappedTrackInfo trackInfo = selector.getCurrentMappedTrackInfo();
        TrackGroupArray groups = (trackInfo != null) ? trackInfo.getTrackGroups(C.TRACK_TYPE_AUDIO) : null;

        // 优先用 ExoPlayer 的 TrackGroup（支持切换），FFmpeg 软解时 groups 为空，降级到 stream API
        if (groups != null && groups.length > 0) {
            showAudioTracksFromPlayer(activity, selector, groups);
        } else if (streamAudioTracks != null && !streamAudioTracks.isEmpty()) {
            showAudioTracksFromStreamApi(activity);
        } else {
            Toast.makeText(activity, trackInfo == null ? "音轨信息尚未就绪" : "无可用音轨", Toast.LENGTH_SHORT).show();
        }
    }

    /** ExoPlayer 有 TrackGroup → 可切换音轨 */
    private void showAudioTracksFromPlayer(Activity activity, DefaultTrackSelector selector, TrackGroupArray groups) {
        final java.util.ArrayList<String> itemLabels = new java.util.ArrayList<>();
        final java.util.ArrayList<Integer> itemGroupIdx = new java.util.ArrayList<>();
        final java.util.ArrayList<Integer> itemTrackIdx = new java.util.ArrayList<>();

        itemLabels.add("默认");
        itemGroupIdx.add(-1);
        itemTrackIdx.add(-1);

        for (int g = 0; g < groups.length; g++) {
            TrackGroup group = groups.get(g);
            for (int t = 0; t < group.length; t++) {
                Format fmt = group.getFormat(t);
                String label = "音轨" + (itemLabels.size());
                if (fmt.language != null && !fmt.language.isEmpty()) {
                    label += "  " + fmt.language;
                } else if (streamAudioTracks != null && t < streamAudioTracks.size()) {
                    StreamResponse.AudioStreamInfo asi = streamAudioTracks.get(t);
                    if (asi.language != null && !asi.language.isEmpty()) label += "  " + asi.language;
                }
                String codecStr = fmt.codecs != null ? fmt.codecs
                        : (fmt.sampleMimeType != null ? fmt.sampleMimeType.replace("audio/", "") : "");
                if (!codecStr.isEmpty()) label += "  " + codecStr;
                if (fmt.channelCount > 0) label += "  " + fmt.channelCount + "ch";
                if (fmt.sampleRate > 0) label += "  " + (fmt.sampleRate / 1000) + "kHz";

                itemLabels.add(label);
                itemGroupIdx.add(g);
                itemTrackIdx.add(t);
            }
        }

        final String[] items = itemLabels.toArray(new String[0]);
        PlayerDialog.list(activity, "选择音轨", items, -1, which -> {
                    if (which < 0 || which >= itemLabels.size()) return;
                    int selGroup = itemGroupIdx.get(which);
                    int selTrack = itemTrackIdx.get(which);
                    if (selGroup >= 0 && selTrack >= 0) {
                        selector.setParameters(
                            selector.buildUponParameters()
                                .clearSelectionOverrides(C.TRACK_TYPE_AUDIO)
                                .setRendererDisabled(C.TRACK_TYPE_AUDIO, false)
                                .setSelectionOverride(C.TRACK_TYPE_AUDIO, groups,
                                    new DefaultTrackSelector.SelectionOverride(selGroup, selTrack))
                                .build()
                        );
                    } else {
                        selector.setParameters(
                            selector.buildUponParameters()
                                .clearSelectionOverrides(C.TRACK_TYPE_AUDIO)
                                .setRendererDisabled(C.TRACK_TYPE_AUDIO, false)
                                .build()
                        );
                    }
                    lastAudioTrackLabel = items[which];
                    lastSubtitleTrackLabel = items[which];
                    cb.onTrackChanged();
                    Toast.makeText(activity, "已切换: " + items[which], Toast.LENGTH_SHORT).show();
                });
    }

    /** ExoPlayer 无 TrackGroup（FFmpeg 软解）→ 用 stream API 试切换（语言匹配 + 重载） */
    private void showAudioTracksFromStreamApi(Activity activity) {
        final String[] items = new String[streamAudioTracks.size()];
        for (int i = 0; i < streamAudioTracks.size(); i++) {
            StreamResponse.AudioStreamInfo asi = streamAudioTracks.get(i);
            String lang = asi.language != null && !asi.language.isEmpty() ? asi.language : "未知";
            String codec = FormatUtils.fmtAudioCodec(asi.codecName);
            String ch = asi.channels > 0 ? (asi.channels == 8 ? "7.1" : asi.channels == 6 ? "5.1" : asi.channels + "ch") : "";
            String br = asi.bps > 0 ? " " + FormatUtils.formatBitrate(asi.bps) : "";
            items[i] = "音轨" + (i + 1) + "  " + lang + "  " + codec + (ch.isEmpty() ? "" : "  " + ch) + br;
        }
        PlayerDialog.list(activity, "选择音轨", items, -1, which -> {
                    if (which < 0 || which >= streamAudioTracks.size()) return;
                    StreamResponse.AudioStreamInfo sel = streamAudioTracks.get(which);
                    String lang = sel.language;
                    if (lang != null && !lang.isEmpty()) {
                        DefaultTrackSelector selector = (DefaultTrackSelector) player.getTrackSelector();
                        selector.setParameters(
                            selector.buildUponParameters()
                                .clearSelectionOverrides(C.TRACK_TYPE_AUDIO)
                                .setRendererDisabled(C.TRACK_TYPE_AUDIO, false)
                                .setPreferredAudioLanguage(lang)
                                .build()
                        );
                        lastAudioTrackLabel = items[which];
                    cb.onTrackChanged();
                    Toast.makeText(activity, "已切换: " + items[which], Toast.LENGTH_SHORT).show();
                    } else {
                        Toast.makeText(activity, "该音轨无语言标记，无法自动切换", Toast.LENGTH_SHORT).show();
                    }
                });
    }

    /** 显示字幕选择弹窗（匹配弹幕设置的美化风格） */
    public void showSubtitleTrackDialog(Activity activity) {
        if (player == null) return;
        DefaultTrackSelector selector = (DefaultTrackSelector) player.getTrackSelector();
        MappingTrackSelector.MappedTrackInfo trackInfo = selector.getCurrentMappedTrackInfo();
        if (trackInfo != null) {
            for (int rendererIndex = 0; rendererIndex < trackInfo.getRendererCount(); rendererIndex++) {
                if (trackInfo.getRendererType(rendererIndex) != C.TRACK_TYPE_TEXT) continue;
                TrackGroupArray groups = trackInfo.getTrackGroups(rendererIndex);
                if (groups.length > 0) {
                    showSubtitleTracksFromPlayer(activity, selector, rendererIndex, groups);
                    return;
                }
            }
        }
        if (streamSubtitleTracks != null && !streamSubtitleTracks.isEmpty()) {
            showSubtitleTracksFromStreamApi(activity);
        } else {
            Toast.makeText(activity, trackInfo == null ? "字幕信息尚未就绪" : "无可用字幕", Toast.LENGTH_SHORT).show();
        }
    }

    /** ExoPlayer 有 TrackGroup → 可切换字幕 */
    private void showSubtitleTracksFromPlayer(Activity activity, DefaultTrackSelector selector, int rendererIndex, TrackGroupArray groups) {
        final java.util.ArrayList<String> itemLabels = new java.util.ArrayList<>();
        final java.util.ArrayList<Integer> itemGroupIdx = new java.util.ArrayList<>();
        final java.util.ArrayList<Integer> itemTrackIdx = new java.util.ArrayList<>();

        itemLabels.add("关闭字幕");
        itemGroupIdx.add(-2);
        itemTrackIdx.add(-2);
        itemLabels.add("默认");
        itemGroupIdx.add(-1);
        itemTrackIdx.add(-1);

        for (int g = 0; g < groups.length; g++) {
            TrackGroup group = groups.get(g);
            for (int t = 0; t < group.length; t++) {
                Format fmt = group.getFormat(t);
                String label = "字幕" + (itemLabels.size() - 1);
                if (fmt.label != null && !fmt.label.isEmpty()) label += "  " + fmt.label;
                if (fmt.language != null && !fmt.language.isEmpty()) {
                    label += "  " + fmt.language;
                } else if (streamSubtitleTracks != null && t < streamSubtitleTracks.size()) {
                    StreamResponse.SubtitleStreamInfo ssi = streamSubtitleTracks.get(t);
                    if (ssi.language != null && !ssi.language.isEmpty()) label += "  " + ssi.language;
                }
                String codecStr = fmt.codecs != null ? fmt.codecs
                        : (fmt.sampleMimeType != null ? fmt.sampleMimeType.replace("text/", "") : "");
                if (!codecStr.isEmpty()) label += "  " + codecStr.toUpperCase();

                itemLabels.add(label);
                itemGroupIdx.add(g);
                itemTrackIdx.add(t);
            }
        }

        final String[] items = itemLabels.toArray(new String[0]);
        PlayerDialog.list(activity, "选择字幕", items, -1, which -> {
                    if (which < 0 || which >= itemLabels.size()) return;
                    int selGroup = itemGroupIdx.get(which);
                    int selTrack = itemTrackIdx.get(which);
                    if (selGroup == -2) {
                        selector.setParameters(
                            selector.buildUponParameters()
                                .clearSelectionOverrides(rendererIndex)
                                .setTrackTypeDisabled(C.TRACK_TYPE_TEXT, true)
                                .build()
                        );
                    } else if (selGroup >= 0 && selTrack >= 0) {
                        selector.setParameters(
                            selector.buildUponParameters()
                                .clearSelectionOverrides(rendererIndex)
                                .setSelectionOverride(rendererIndex, groups,
                                    new DefaultTrackSelector.SelectionOverride(selGroup, selTrack))
                                .setTrackTypeDisabled(C.TRACK_TYPE_TEXT, false)
                                .build()
                        );
                    } else {
                        selector.setParameters(
                            selector.buildUponParameters()
                                .clearSelectionOverrides(rendererIndex)
                                .setTrackTypeDisabled(C.TRACK_TYPE_TEXT, false)
                                .build()
                        );
                    }
                    lastAudioTrackLabel = items[which];
                    lastSubtitleTrackLabel = items[which];
                    cb.onTrackChanged();
                    Toast.makeText(activity, "已切换: " + items[which], Toast.LENGTH_SHORT).show();
                });
    }

    /** ExoPlayer 无 TrackGroup（FFmpeg 软解）→ 用 stream API 试切换（语言匹配） */
    private void showSubtitleTracksFromStreamApi(Activity activity) {
        final String[] items = new String[streamSubtitleTracks.size() + 1];
        items[0] = "关闭字幕";
        for (int i = 0; i < streamSubtitleTracks.size(); i++) {
            StreamResponse.SubtitleStreamInfo ssi = streamSubtitleTracks.get(i);
            String lang = ssi.language != null && !ssi.language.isEmpty() ? ssi.language : "未知";
            String codec = ssi.codecName != null ? ssi.codecName.toUpperCase() : "?";
            String def = ssi.isDefault != 0 ? " [默认]" : "";
            items[i + 1] = "字幕" + (i + 1) + "  " + lang + "  " + codec + def;
        }
        PlayerDialog.list(activity, "选择字幕", items, -1, which -> {
                    if (which < 0) return;
                    DefaultTrackSelector selector = (DefaultTrackSelector) player.getTrackSelector();
                    if (which == 0) {
                        // 关闭字幕
                        selector.setParameters(
                            selector.buildUponParameters()
                                .setTrackTypeDisabled(C.TRACK_TYPE_TEXT, true)
                                .build()
                        );
                    } else {
                        int idx = which - 1;
                        if (idx < streamSubtitleTracks.size()) {
                            StreamResponse.SubtitleStreamInfo sel = streamSubtitleTracks.get(idx);
                            String lang = sel.language;
                            if (lang != null && !lang.isEmpty()) {
                                selector.setParameters(
                                    selector.buildUponParameters()
                                        .setTrackTypeDisabled(C.TRACK_TYPE_TEXT, false)
                                        .setPreferredTextLanguage(lang)
                                        .build()
                                );
                            }
                        }
                    }
                    lastAudioTrackLabel = items[which];
                    lastSubtitleTrackLabel = items[which];
                    cb.onTrackChanged();
                    Toast.makeText(activity, "已切换: " + items[which], Toast.LENGTH_SHORT).show();
                });
    }

    // ========== 内部 ==========

    public void reloadPlayback() {
        cb.reloadPlayback(); // triggers loadPlayInfo again
    }
}




