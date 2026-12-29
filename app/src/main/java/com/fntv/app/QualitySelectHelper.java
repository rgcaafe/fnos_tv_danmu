package com.fntv.app;

import android.content.SharedPreferences;
import android.net.Uri;
import android.app.Activity;
import android.os.Build;
import android.util.Log;

import com.fntv.app.api.FnApiManager;
import com.fntv.app.api.model.ApiResponse;
import com.fntv.app.api.model.PlayLinkResponse;
import com.fntv.app.api.model.StreamResponse;

import java.util.ArrayList;
import java.util.Collections;
import java.util.HashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;

import retrofit2.Call;

/** 画质选择辅助类 */
public class QualitySelectHelper {

    private static final String TAG = "QualitySelect";
    private final Activity activity;
    private final FnApiManager apiManager;
    private final QualityCallback qCallback;
    private final SharedPreferences workPreferences;
    private String workPreferenceKey;
    private String preferredResolution;
    private int mediaVersion;

    /** 画质选项 */
    public static class QualityOption {
        public final String label;
        public final String resolution;
        public final int bitrate;
        public final boolean progressive;
        public final boolean isM3u8;
        public final boolean isOriginal;

        public QualityOption(String label, String resolution, int bitrate, boolean progressive, boolean isM3u8, boolean isOriginal) {
            this.label = label;
            this.resolution = resolution;
            this.bitrate = bitrate;
            this.progressive = progressive;
            this.isM3u8 = isM3u8;
            this.isOriginal = isOriginal;
        }
    }

    /** 切换回调 */
    public interface QualityCallback {
        void onOriginalSelected();
        void onPlayLinkChanged(String playLink, String resolution, int bitrate);
        boolean hasSelectedSubtitle();
        String getMediaGuid();
        String getAccount();
        long getPlaybackPosition(); // 当前播放进度（秒）
    }

    interface PlayLinkCallback {
        void onResult(String playLink, QualityOption option);
    }

    public QualitySelectHelper(Activity activity, FnApiManager apiManager, QualityCallback qCallback) {
        this.activity = activity;
        this.apiManager = apiManager;
        this.qCallback = qCallback;
        this.workPreferences = activity.getSharedPreferences("work_quality_preferences", Activity.MODE_PRIVATE);
    }

    void onMediaChanged() {
        mediaVersion++;
    }

    String getPreferredResolution() {
        return preferredResolution;
    }

    boolean hasWorkPreferenceKey() {
        return workPreferenceKey != null;
    }

    void bindWork(String server, String workGuid) {
        workPreferenceKey = Uri.encode(server) + "/" + Uri.encode(qCallback.getAccount())
                + "/" + Uri.encode(workGuid);
        preferredResolution = workPreferences.getString(workPreferenceKey, null);
    }

    void setPreferredResolution(String resolution) {
        preferredResolution = resolution;
        if (workPreferenceKey != null) {
            workPreferences.edit().putString(workPreferenceKey, resolution).apply();
        }
    }

    void resolvePreferredQuality(StreamResponse stream, long startTs, PlayLinkCallback callback) {
        if (preferredResolution != null && stream != null && stream.qualities != null) {
            List<QualityOption> options = buildOptions(stream.qualities);
            QualityOption option = options.get(findOption(options, preferredResolution));
            if (!option.isOriginal) {
                requestPlayLink(stream, option, startTs, callback);
                return;
            }
        }
        callback.onResult(null, null);
    }

    /** 加载画质列表并显示弹窗 */
    public void showQualityDialog(String currentResolution) {
        if (qCallback.getMediaGuid() == null) {
            return;
        }
        final int version = mediaVersion;
        Map<String, Object> body = new HashMap<>();
        Map<String, Object> header = new HashMap<>();
        header.put("User-Agent", new String[]{"Mozilla/5.0 (Windows NT 10.0; Win64; x64) AppleWebKit/537.36"});
        body.put("header", header);
        body.put("media_guid", qCallback.getMediaGuid());
        body.put("level", 1);
        String account = qCallback.getAccount();
        try {
            java.security.MessageDigest md = java.security.MessageDigest.getInstance("MD5");
            byte[] digest = md.digest(account.getBytes("UTF-8"));
            StringBuilder sb = new StringBuilder();
            for (byte b : digest) sb.append(String.format("%02x", b & 0xff));
            body.put("ip", sb.toString());
        } catch (Exception e) {
            body.put("ip", "");
        }
        body.put("nonce", String.valueOf(100000 + (int) (Math.random() * 900000)));

        apiManager.getApi().getStream(body).enqueue(new retrofit2.Callback<ApiResponse<StreamResponse>>() {
            @Override
            public void onResponse(retrofit2.Call<ApiResponse<StreamResponse>> call,
                                   retrofit2.Response<ApiResponse<StreamResponse>> response) {
                if (version != mediaVersion || activity.isFinishing() || activity.isDestroyed()) {
                    return;
                }
                if (!response.isSuccessful() || response.body() == null || response.body().code != 0
                        || response.body().data == null || response.body().data.qualities == null
                        || response.body().data.qualities.isEmpty()) {
                    Log.w(TAG, "画质列表为空");
                    PlayerDialog.message(activity, "画质选择", "无可用画质");
                    return;
                }
                showDialog(response.body().data, currentResolution, version);
            }

            @Override
            public void onFailure(Call<ApiResponse<StreamResponse>> call, Throwable t) {
                Log.e(TAG, "获取画质失败: " + t.getMessage());
            }
        });
    }

    /** 构建画质选项 */
    private static List<QualityOption> buildOptions(List<StreamResponse.Quality> qualities) {
        Map<String, List<StreamResponse.Quality>> groups = new HashMap<>();
        for (StreamResponse.Quality q : qualities) {
            if (q == null || q.resolution == null || q.resolution.isEmpty()) {
                continue;
            }
            if (!groups.containsKey(q.resolution)) groups.put(q.resolution, new ArrayList<StreamResponse.Quality>());
            groups.get(q.resolution).add(q);
        }

        List<String> sortedRes = new ArrayList<>(groups.keySet());
        Collections.sort(sortedRes, (a, b) -> resToNum(b) - resToNum(a));

        List<QualityOption> result = new ArrayList<>();
        String highestRes = sortedRes.isEmpty() ? null : sortedRes.get(0);
        result.add(new QualityOption("原画", "", 0, true, false, true));

        for (String res : sortedRes) {
            List<StreamResponse.Quality> list = groups.get(res);
            boolean isHighest = res.equals(highestRes);
            if (isHighest && list.size() <= 1) continue;
            Collections.sort(list, (a, b) -> b.bitrate - a.bitrate);
            StreamResponse.Quality pick = isHighest ? list.get(1) : list.get(0);
            result.add(new QualityOption(formatResLabel(res), res, pick.bitrate, pick.progressive, pick.isM3u8, false));
        }
        return result;
    }

    /** 分辨率转可比对数字（4K→2160, 1080→1080, 720→720） */
    private static int resToNum(String res) {
        if (res == null) return 0;
        String up = res.toUpperCase(Locale.ROOT);
        if (up.contains("K")) {
            // "4K" / "4k" → 2160
            try {
                int k = Integer.parseInt(up.replaceAll("[^0-9]", ""));
                return k * 540; // 4K ≈ 2160
            } catch (Exception e) { return 0; }
        }
        try { return Integer.parseInt(res.replaceAll("[^0-9]", "")); } catch (Exception e) { return 0; }
    }

    /** 分辨率显示标签（4K→"4K", 1080→"1080p"） */
    private static String formatResLabel(String res) {
        if (res == null) return "";
        String up = res.toUpperCase(Locale.ROOT);
        if (up.contains("K")) return up; // "4K" → "4K"
        return res + "p";
    }

    static boolean sameResolution(String first, String second) {
        return first != null && second != null
                && resolutionKey(first).equals(resolutionKey(second));
    }

    private static String resolutionKey(String resolution) {
        String key = resolution.trim().toLowerCase(Locale.ROOT);
        if (key.equals("原画") || key.equals("原片") || key.equals("original")) {
            return "";
        }
        if (key.matches("[0-9]{3,4}p?|[0-9]{1,2}k")) {
            return String.valueOf(resToNum(key));
        }
        return key;
    }

    private static int findOption(List<QualityOption> options, String resolution) {
        for (int i = 0; i < options.size(); i++) {
            if (sameResolution(options.get(i).resolution, resolution)) {
                return i;
            }
        }
        return 0;
    }

    private void showDialog(StreamResponse stream, String currentResolution, int version) {
        List<QualityOption> options = buildOptions(stream.qualities);
        int currentIndex = findOption(options, currentResolution);
        String[] items = new String[options.size()];
        for (int i = 0; i < options.size(); i++) {
            items[i] = options.get(i).label;
        }

        PlayerDialog.list(activity, "画质选择", items, currentIndex, which -> {
            if (version != mediaVersion || which < 0 || which >= options.size()) {
                return;
            }
            QualityOption selected = options.get(which);
            setPreferredResolution(selected.resolution);
            // 选中回退后的当前画质也会更新后续剧集的偏好。
            mediaVersion++;
            if (which == currentIndex) {
                return;
            }
            if (selected.isOriginal) {
                qCallback.onOriginalSelected();
            } else {
                requestPlayLink(stream, selected, qCallback.getPlaybackPosition(), (link, option) -> {
                    if (link == null) {
                        qCallback.onPlayLinkChanged("", "", 0);
                    } else {
                        qCallback.onPlayLinkChanged(link, option.resolution, option.bitrate);
                    }
                });
            }
        });
    }

    private void requestPlayLink(StreamResponse stream, QualityOption selected,
                                 long startTs, PlayLinkCallback callback) {
        final int version = mediaVersion;
        Map<String, Object> body = new HashMap<>();
        body.put("media_guid", qCallback.getMediaGuid());
        if (stream.videoStream != null) {
            body.put("video_guid", stream.videoStream.guid != null ? stream.videoStream.guid : "");
        }
        if (Build.VERSION.SDK_INT == Build.VERSION_CODES.KITKAT) {
            body.put("video_encoder", "h264");
        } else if (stream.videoStream != null) {
            body.put("video_encoder", stream.videoStream.codecName != null ? stream.videoStream.codecName : "");
        }
        body.put("resolution", selected.resolution);
        body.put("bitrate", selected.bitrate);
        body.put("startTimestamp", startTs);

        if (stream.audioStreams != null && !stream.audioStreams.isEmpty()) {
            StreamResponse.AudioStreamInfo a = stream.audioStreams.get(0);
            body.put("audio_encoder", a.codecName != null ? a.codecName : "");
            body.put("audio_guid", a.guid != null ? a.guid : "");
            body.put("channels", a.channels);
        }
        if (qCallback.hasSelectedSubtitle() && stream.subtitleStreams != null && !stream.subtitleStreams.isEmpty()) {
            body.put("subtitle_guid", stream.subtitleStreams.get(0).guid != null ? stream.subtitleStreams.get(0).guid : "");
        }

        Log.d(TAG, "play/play 请求: " + new com.google.gson.Gson().toJson(body));

        apiManager.getApi().getPlayLink(body).enqueue(new retrofit2.Callback<ApiResponse<PlayLinkResponse>>() {
            @Override
            public void onResponse(retrofit2.Call<ApiResponse<PlayLinkResponse>> call,
                                   retrofit2.Response<ApiResponse<PlayLinkResponse>> response) {
                if (version != mediaVersion || activity.isFinishing() || activity.isDestroyed()) {
                    return;
                }
                if (response.isSuccessful() && response.body() != null && response.body().code == 0
                        && response.body().data != null && response.body().data.playLink != null
                        && !response.body().data.playLink.isEmpty()) {
                    String playLink = response.body().data.playLink;
                    Log.d(TAG, "play/play 返回 link=" + playLink);
                    callback.onResult(playLink, selected);
                } else {
                    Log.w(TAG, "play/play 失败，使用原画重试");
                    callback.onResult(null, null);
                }
            }

            @Override
            public void onFailure(Call<ApiResponse<PlayLinkResponse>> call, Throwable t) {
                Log.e(TAG, "play/play 请求失败: " + t.getMessage());
                if (version != mediaVersion || activity.isFinishing() || activity.isDestroyed()) {
                    return;
                }
                callback.onResult(null, null);
            }
        });
    }
}
