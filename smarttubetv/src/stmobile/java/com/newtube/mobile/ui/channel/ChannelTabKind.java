package com.newtube.mobile.ui.channel;

import android.util.Base64;

import androidx.annotation.Nullable;

import java.net.URLDecoder;
import java.nio.charset.StandardCharsets;

/**
 * NEWTUBE(channel-header): which tab of the channel a section opens, read from the browse params of
 * its shelf ({@code MediaGroup.getParams()}). Section titles are translated ("Videos", "Vídeos",
 * "Directo"...), the params are not: they are a protobuf whose field 2 is the tab's name
 * ({@code EgZ2aWRlb3M...} = 0x12, 6, "videos"; {@code EgdzdHJlYW1z...} = "streams").
 */
final class ChannelTabKind {
    static final String VIDEOS = "videos";
    static final String LIVE = "streams";

    private ChannelTabKind() {
    }

    /** The tab's name ("videos", "streams", "playlists"...), or null when the params say none. */
    @Nullable
    static String of(@Nullable String params) {
        if (params == null || params.isEmpty()) {
            return null;
        }

        byte[] bytes;
        try {
            String raw = params.contains("%") ? URLDecoder.decode(params, "UTF-8") : params;
            // Web-safe or plain, padded or not: android.util.Base64 (java.util.Base64 is API 26).
            raw = raw.replace('-', '+').replace('_', '/');
            bytes = Base64.decode(raw, Base64.DEFAULT);
        } catch (Exception e) {
            return null;
        }

        // Field 2, wire type 2 (length-delimited): tag byte 0x12, then a one-byte length.
        if (bytes.length < 3 || bytes[0] != 0x12) {
            return null;
        }
        int length = bytes[1] & 0xFF;
        if (length == 0 || length > 40 || 2 + length > bytes.length) {
            return null;
        }
        for (int i = 2; i < 2 + length; i++) {
            if (bytes[i] < 'a' || bytes[i] > 'z') {
                return null; // a tab name is lower-case letters
            }
        }
        return new String(bytes, 2, length, StandardCharsets.US_ASCII);
    }

    /** The tabs YouTube offers Latest / Popular / Oldest on (Shorts too, but the phone drops Shorts). */
    static boolean isSortable(@Nullable String kind) {
        return VIDEOS.equals(kind) || LIVE.equals(kind);
    }
}
