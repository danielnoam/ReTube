package com.newtube.mobile.ui.channel;

import android.app.Activity;
import android.content.res.ColorStateList;
import android.text.TextUtils;
import android.view.View;
import android.widget.ImageView;
import android.widget.TextView;

import androidx.annotation.Nullable;
import androidx.core.content.ContextCompat;

import com.bumptech.glide.Glide;
import com.bumptech.glide.load.resource.bitmap.CenterCrop;
import com.bumptech.glide.load.resource.bitmap.RoundedCorners;
import com.google.android.material.appbar.AppBarLayout;
import com.google.android.material.button.MaterialButton;
import com.liskovsoft.mediaserviceinterfaces.data.ChannelHeader;
import com.liskovsoft.smartyoutubetv2.tv.R;

/**
 * NEWTUBE(channel-header): the channel page's header and what the toolbar shows of it.
 *
 * <p>Expanded, the header carries the banner, avatar, name, @handle, counts, the first lines of
 * the description and Subscribe; the toolbar then shows only Back, Search and More. Once the header
 * has mostly scrolled under the pinned tabs, the toolbar takes over the channel's small avatar,
 * name and a compact Subscribe, as YouTube's does. Without a header (none in the response) the
 * toolbar shows the name and the compact Subscribe from the start: the page as it was, plus
 * Subscribe.</p>
 */
final class ChannelHeaderViews implements AppBarLayout.OnOffsetChangedListener {
    /** Share of the header that has scrolled away when the toolbar takes over its avatar and name. */
    private static final float TOOLBAR_TAKEOVER = 0.8f;
    /** Banner width : height. YouTube's phone banner is a wide strip of the centre of the image. */
    private static final float BANNER_RATIO = 5.2f;

    private final Activity mActivity;
    private final View mHeader;
    private final ImageView mBanner;
    private final ImageView mAvatar;
    private final TextView mName;
    private final TextView mHandle;
    private final TextView mCounts;
    private final View mDescriptionRow;
    private final TextView mDescription;
    private final MaterialButton mSubscribe;
    private final ImageView mToolbarAvatar;
    private final TextView mToolbarTitle;
    private final MaterialButton mToolbarSubscribe;
    private final AppBarLayout mAppBar;

    @Nullable
    private ChannelHeader mBound;
    private boolean mSubscribed;
    /** The header has scrolled (mostly) away: the toolbar shows the channel. */
    private boolean mCollapsed;
    /** Search is open: the toolbar's middle is the search field, not the channel. */
    private boolean mSearching;
    private boolean mSubscribeAvailable;

    ChannelHeaderViews(Activity activity, Runnable onSubscribe, Runnable onAbout) {
        mActivity = activity;
        mHeader = activity.findViewById(R.id.mobile_channel_header);
        mBanner = activity.findViewById(R.id.mobile_channel_banner);
        mAvatar = activity.findViewById(R.id.mobile_channel_avatar);
        mName = activity.findViewById(R.id.mobile_channel_name);
        mHandle = activity.findViewById(R.id.mobile_channel_handle);
        mCounts = activity.findViewById(R.id.mobile_channel_counts);
        mDescriptionRow = activity.findViewById(R.id.mobile_channel_description_row);
        mDescription = activity.findViewById(R.id.mobile_channel_description);
        mSubscribe = activity.findViewById(R.id.mobile_channel_subscribe);
        mToolbarAvatar = activity.findViewById(R.id.mobile_channel_toolbar_avatar);
        mToolbarTitle = activity.findViewById(R.id.mobile_channel_title);
        mToolbarSubscribe = activity.findViewById(R.id.mobile_channel_toolbar_subscribe);

        mSubscribe.setOnClickListener(v -> onSubscribe.run());
        mToolbarSubscribe.setOnClickListener(v -> onSubscribe.run());
        mDescriptionRow.setOnClickListener(v -> onAbout.run());
        mBanner.addOnLayoutChangeListener((v, l, t, r, b, ol, ot, or, ob) -> sizeBanner(r - l));

        mAppBar = activity.findViewById(R.id.mobile_channel_appbar);
        mAppBar.addOnOffsetChangedListener(this);
    }

    @Nullable
    ChannelHeader getBound() {
        return mBound;
    }

    boolean isSubscribed() {
        return mSubscribed;
    }

    /** The page's header, or null when it brought none (then the toolbar shows the channel). */
    void bind(@Nullable ChannelHeader header) {
        boolean wasBound = mBound != null;
        mBound = header;

        if (header == null) {
            mHeader.setVisibility(View.GONE);
            mCollapsed = true;
            syncToolbar();
            return;
        }

        mHeader.setVisibility(View.VISIBLE);
        if (!wasBound) {
            // A new channel's header starts open (a refresh's rebind leaves it where it is).
            mCollapsed = false;
            mAppBar.setExpanded(true, false);
        }
        mName.setText(header.getTitle());
        mToolbarTitle.setText(header.getTitle());
        setOrHide(mHandle, header.getHandle());
        setOrHide(mCounts, joinCounts(header.getSubscriberCount(), header.getVideoCount()));

        String description = header.getDescription();
        mDescriptionRow.setVisibility(View.VISIBLE);
        mDescription.setText(description != null ? description.replace('\n', ' ') : "");
        mDescription.setVisibility(TextUtils.isEmpty(description) ? View.GONE : View.VISIBLE);

        String avatar = header.getAvatarUrl();
        if (avatar != null) {
            Glide.with(mActivity).load(avatar).circleCrop()
                    .placeholder(R.drawable.bg_card_avatar_placeholder)
                    .error(R.drawable.bg_card_avatar_placeholder)
                    .into(mAvatar);
            Glide.with(mActivity).load(avatar).circleCrop()
                    .placeholder(R.drawable.bg_card_avatar_placeholder)
                    .into(mToolbarAvatar);
        } else {
            mAvatar.setImageResource(R.drawable.bg_card_avatar_placeholder);
            mToolbarAvatar.setImageResource(R.drawable.bg_card_avatar_placeholder);
        }

        String banner = header.getBannerUrl();
        if (banner != null) {
            mBanner.setVisibility(View.VISIBLE);
            int radius = mActivity.getResources().getDimensionPixelSize(R.dimen.mobile_card_corner_radius);
            Glide.with(mActivity).load(banner)
                    .transform(new CenterCrop(), new RoundedCorners(radius))
                    .into(mBanner);
        } else {
            Glide.with(mActivity).clear(mBanner);
            mBanner.setVisibility(View.GONE);
        }

        syncToolbar();
    }

    /** Subscribe shows once the page knows which channel it is. */
    void setSubscribeAvailable(boolean available) {
        mSubscribeAvailable = available;
        mSubscribe.setVisibility(available ? View.VISIBLE : View.GONE);
        syncToolbar();
    }

    void setSubscribed(boolean subscribed) {
        mSubscribed = subscribed;
        styleSubscribe(mSubscribe, subscribed);
        styleSubscribe(mToolbarSubscribe, subscribed);
    }

    void setSearching(boolean searching) {
        mSearching = searching;
        syncToolbar();
    }

    @Override
    public void onOffsetChanged(AppBarLayout appBarLayout, int verticalOffset) {
        if (mBound == null) {
            return;
        }
        int height = mHeader.getHeight();
        boolean collapsed = height > 0 && -verticalOffset >= height * TOOLBAR_TAKEOVER;
        if (collapsed != mCollapsed) {
            mCollapsed = collapsed;
            syncToolbar();
        }
    }

    /** Expanded header: the toolbar is bare. Collapsed, or no header: it names the channel. */
    private void syncToolbar() {
        boolean showChannel = (mBound == null || mCollapsed) && !mSearching;
        mToolbarTitle.setVisibility(mSearching ? View.GONE : (showChannel ? View.VISIBLE : View.INVISIBLE));
        mToolbarAvatar.setVisibility(showChannel && mBound != null && mBound.getAvatarUrl() != null ? View.VISIBLE : View.GONE);
        mToolbarSubscribe.setVisibility(showChannel && mSubscribeAvailable ? View.VISIBLE : View.GONE);
    }

    /** The main-action pill while not subscribed, the quiet grey once subscribed (the watch page's). */
    private void styleSubscribe(MaterialButton button, boolean subscribed) {
        button.setText(subscribed ? R.string.mobile_watch_subscribed : R.string.mobile_watch_subscribe);
        button.setBackgroundTintList(ColorStateList.valueOf(ContextCompat.getColor(mActivity,
                subscribed ? R.color.mobile_color_subscribed_button : R.color.mobile_color_inverse_surface)));
        button.setTextColor(ContextCompat.getColor(mActivity,
                subscribed ? R.color.mobile_color_on_surface : R.color.mobile_color_on_inverse_surface));
    }

    private void sizeBanner(int width) {
        if (width <= 0) {
            return;
        }
        float density = mActivity.getResources().getDisplayMetrics().density;
        int height = Math.round(Math.max(56 * density, Math.min(140 * density, width / BANNER_RATIO)));
        if (mBanner.getLayoutParams().height != height) {
            mBanner.getLayoutParams().height = height;
            mBanner.post(mBanner::requestLayout);
        }
    }

    @Nullable
    static String joinCounts(@Nullable String subscribers, @Nullable String videos) {
        if (TextUtils.isEmpty(subscribers)) {
            return TextUtils.isEmpty(videos) ? null : videos;
        }
        return TextUtils.isEmpty(videos) ? subscribers : subscribers + " · " + videos;
    }

    private static void setOrHide(TextView view, @Nullable String text) {
        view.setText(text);
        view.setVisibility(TextUtils.isEmpty(text) ? View.GONE : View.VISIBLE);
    }
}
