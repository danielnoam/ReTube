package com.newtube.mobile.ui.channel;

import android.app.Activity;
import android.text.TextUtils;
import android.view.LayoutInflater;
import android.view.View;
import android.view.ViewGroup;
import android.widget.ImageView;
import android.widget.LinearLayout;
import android.widget.TextView;

import androidx.annotation.DrawableRes;
import androidx.annotation.Nullable;

import com.google.android.material.bottomsheet.BottomSheetDialog;
import com.liskovsoft.mediaserviceinterfaces.ContentService;
import com.liskovsoft.mediaserviceinterfaces.data.ChannelHeader;
import com.liskovsoft.mediaserviceinterfaces.data.ChannelLink;
import com.liskovsoft.sharedutils.mylogger.Log;
import com.liskovsoft.smartyoutubetv2.common.utils.Utils;
import com.liskovsoft.smartyoutubetv2.tv.R;
import com.liskovsoft.youtubeapi.service.YouTubeServiceManager;

import io.reactivex.rxjava3.disposables.Disposable;

import java.util.List;

/**
 * NEWTUBE(channel-header): the channel's About sheet - the whole description, its links, the
 * channel's details (address, subscribers, videos, views, joined, country) and Share channel.
 * Everything but the links is already in the page's header; the links come from one small
 * anonymous request made when the sheet opens ({@link ContentService#getChannelLinksObserve}), and
 * a failure there only hides the Links section.
 */
final class ChannelAboutSheet {
    private static final String TAG = ChannelAboutSheet.class.getSimpleName();

    private ChannelAboutSheet() {
    }

    static void show(Activity activity, ChannelHeader header, Runnable onShare) {
        BottomSheetDialog sheet = new BottomSheetDialog(activity);
        View content = LayoutInflater.from(activity).inflate(R.layout.sheet_mobile_channel_about, null);

        TextView description = content.findViewById(R.id.channel_about_description);
        if (TextUtils.isEmpty(header.getDescription())) {
            description.setVisibility(View.GONE);
        } else {
            description.setText(header.getDescription());
        }

        LinearLayout details = content.findViewById(R.id.channel_about_details);
        addRow(details, R.drawable.ic_channel_about_globe, channelUrl(header).replace("https://www.", ""), null, null);
        addRow(details, R.drawable.ic_channel_about_person, header.getSubscriberCount(), null, null);
        addRow(details, R.drawable.ic_channel_about_videos, header.getVideoCount(), null, null);
        addRow(details, R.drawable.ic_channel_about_views, header.getViewCount(), null, null);
        addRow(details, R.drawable.ic_channel_about_info, header.getJoinedDate(), null, null);
        addRow(details, R.drawable.ic_channel_about_place, header.getCountry(), null, null);
        addRow(details, R.drawable.ic_menu_share, activity.getString(R.string.mobile_channel_share), null, v -> {
            sheet.dismiss();
            onShare.run();
        });

        View linksTitle = content.findViewById(R.id.channel_about_links_title);
        View linksProgress = content.findViewById(R.id.channel_about_links_progress);
        LinearLayout links = content.findViewById(R.id.channel_about_links);

        Disposable request = contentService().getChannelLinksObserve(header.getChannelId()).subscribe(
                list -> {
                    linksProgress.setVisibility(View.GONE);
                    showLinks(activity, sheet, linksTitle, links, list);
                },
                error -> {
                    Log.e(TAG, "Channel links: %s", error.getMessage());
                    linksProgress.setVisibility(View.GONE);
                },
                () -> linksProgress.setVisibility(View.GONE));
        sheet.setOnDismissListener(d -> request.dispose());

        sheet.setContentView(content);
        sheet.show();
    }

    /** youtube.com/@handle when the channel has one, else its id address. */
    static String channelUrl(ChannelHeader header) {
        String handle = header.getHandle();
        return handle != null && handle.startsWith("@")
                ? "https://www.youtube.com/" + handle
                : "https://www.youtube.com/channel/" + header.getChannelId();
    }

    private static void showLinks(Activity activity, BottomSheetDialog sheet, View title, LinearLayout parent,
                                  @Nullable List<ChannelLink> links) {
        if (links == null || links.isEmpty()) {
            return;
        }
        title.setVisibility(View.VISIBLE);
        for (ChannelLink link : links) {
            addRow(parent, R.drawable.ic_channel_about_link, link.getTitle(), link.getDisplayUrl(), v -> {
                sheet.dismiss();
                Utils.openLinkExt(activity, link.getUrl());
            });
        }
    }

    private static void addRow(LinearLayout parent, @DrawableRes int icon, @Nullable String text,
                               @Nullable String secondary, @Nullable View.OnClickListener onClick) {
        if (TextUtils.isEmpty(text)) {
            return; // a detail the channel has not got
        }
        View row = LayoutInflater.from(parent.getContext())
                .inflate(R.layout.item_mobile_channel_about_row, parent, false);
        ((ImageView) row.findViewById(R.id.channel_about_row_icon)).setImageResource(icon);
        ((TextView) row.findViewById(R.id.channel_about_row_text)).setText(text);
        TextView secondaryView = row.findViewById(R.id.channel_about_row_secondary);
        if (!TextUtils.isEmpty(secondary)) {
            secondaryView.setText(secondary);
            secondaryView.setVisibility(View.VISIBLE);
        }
        if (onClick != null) {
            row.setOnClickListener(onClick);
            row.setBackgroundResource(resolveSelectableBackground(parent));
        }
        parent.addView(row, new ViewGroup.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT));
    }

    private static int resolveSelectableBackground(View view) {
        android.util.TypedValue value = new android.util.TypedValue();
        view.getContext().getTheme().resolveAttribute(android.R.attr.selectableItemBackground, value, true);
        return value.resourceId;
    }

    private static ContentService contentService() {
        return YouTubeServiceManager.instance().getContentService();
    }
}
