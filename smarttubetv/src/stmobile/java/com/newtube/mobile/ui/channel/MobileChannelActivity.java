package com.newtube.mobile.ui.channel;

import android.content.Intent;
import android.content.res.Configuration;
import android.os.Bundle;
import android.text.TextUtils;
import android.view.KeyEvent;
import android.view.View;
import android.view.inputmethod.EditorInfo;
import android.view.inputmethod.InputMethodManager;
import android.widget.EditText;
import android.widget.ImageButton;
import android.widget.LinearLayout;
import android.widget.PopupMenu;
import android.widget.ProgressBar;
import android.widget.TextView;

import androidx.annotation.NonNull;
import androidx.annotation.Nullable;
import androidx.recyclerview.widget.ConcatAdapter;
import androidx.recyclerview.widget.GridLayoutManager;
import androidx.recyclerview.widget.RecyclerView;
import androidx.swiperefreshlayout.widget.SwipeRefreshLayout;

import com.google.android.material.snackbar.Snackbar;
import com.google.android.material.tabs.TabLayout;
import com.liskovsoft.mediaserviceinterfaces.ContentService;
import com.liskovsoft.mediaserviceinterfaces.data.ChannelHeader;
import com.liskovsoft.mediaserviceinterfaces.data.MediaGroup;
import com.liskovsoft.sharedutils.helpers.Helpers;
import com.liskovsoft.sharedutils.mylogger.Log;
import com.liskovsoft.sharedutils.rx.RxHelper;
import com.liskovsoft.smartyoutubetv2.common.app.models.data.Video;
import com.liskovsoft.smartyoutubetv2.common.app.models.data.VideoGroup;
import com.liskovsoft.smartyoutubetv2.common.app.presenters.ChannelPresenter;
import com.liskovsoft.smartyoutubetv2.common.app.views.ChannelView;
import com.liskovsoft.smartyoutubetv2.common.utils.LoadFailure;
import com.liskovsoft.smartyoutubetv2.common.utils.Utils;
import com.liskovsoft.smartyoutubetv2.tv.R;
import com.liskovsoft.youtubeapi.service.YouTubeServiceManager;
import com.liskovsoft.youtubeapi.service.YouTubeSignInService;
import com.newtube.mobile.ui.browse.VideoCardAdapter;
import com.newtube.mobile.ui.common.FilteredPageTopUp;
import com.newtube.mobile.ui.common.MobileActivity;
import com.newtube.mobile.ui.common.MobileSnackbar;
import com.newtube.mobile.ui.common.ShortsFilter;
import com.newtube.mobile.ui.playback.MiniPlayerBridge;
import com.newtube.mobile.ui.playback.MobileMiniPlayerController;

import io.reactivex.rxjava3.core.Observable;
import io.reactivex.rxjava3.disposables.Disposable;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/**
 * Touch Channel page (Wave 4a; tabbed 2026-07-09).
 *
 * <p>The touch replacement for the Leanback {@code ChannelFragment}/{@code ChannelActivity}.
 * {@link ChannelView} delivers MULTIPLE {@link VideoGroup}s (one per channel section:
 * Videos, Live, Playlists, Shorts, ...). YouTube-style but pure Material: each section is a
 * {@link TabLayout} tab, and the selected section renders below as the standard full-width
 * card feed (the same {@link VideoCardAdapter} as Home/Search) — no nested carousels, no
 * interleaved mega-list.</p>
 *
 * <p>Drives the unchanged {@link ChannelPresenter} via the standard MVP seam. Routing is
 * fully natural: tapping a plain video plays it ({@code MobilePlaybackActivity}); tapping a
 * playlist/sub-channel item opens {@code MobileChannelUploadsActivity}/this screen again
 * (via {@code VideoActionPresenter.apply()}); long-press/⋮ shows the context menu through
 * the Wave-3 {@code MobileAppDialogActivity}.</p>
 *
 * <p>NEWTUBE(channel-header): above the tabs, the channel's header with Subscribe
 * ({@link ChannelHeaderViews}, About sheet in {@link ChannelAboutSheet}); Latest / Popular / Oldest
 * chips over the Videos and Live tabs; and a search in the channel whose results open as one more
 * tab, "Results", closed with the toolbar's X or Back.</p>
 */
public class MobileChannelActivity extends MobileActivity
        implements ChannelView, MiniPlayerBridge.MiniHost {
    private static final String TAG = MobileChannelActivity.class.getSimpleName();
    private static final int SCROLL_END_THRESHOLD_ITEMS = 6;
    /** NEWTUBE(channel-header): the search results tab's section id (VideoGroup ids are hash codes). */
    private static final int SEARCH_SECTION_ID = Integer.MIN_VALUE + 0x5EA;
    /** The order of YouTube's sort chips on a channel tab: Latest, Popular, Oldest. */
    private static final int[] SORT_LABELS = {
            R.string.mobile_channel_sort_latest, R.string.mobile_channel_sort_popular, R.string.mobile_channel_sort_oldest};

    /** A channel section, keyed by its {@link VideoGroup#getId()} so continuations/replacements
     *  for the same row merge into it instead of creating a duplicate tab. */
    private static final class Section {
        final int id;
        String title;
        final List<Video> videos = new ArrayList<>();
        /** NEWTUBE(shorts): pages this tab fetches itself when its dropped Shorts left it short. */
        final FilteredPageTopUp topUp = new FilteredPageTopUp();
        /**
         * NEWTUBE(shorts): the group this tab pages - its last video (a Short, maybe) is the anchor
         * for the next page, so a tab whose cards were all Shorts can still continue.
         */
        VideoGroup group;
        /** NEWTUBE(channel-header): the channel tab it opens (ChannelTabKind), null if unknown. */
        String kind;
        /** Index into {@link #SORT_LABELS} of the order shown; 0 = Latest, the tab as it came. */
        int sortIndex;
        /** YouTube's sort options for this tab, once asked for (same order as SORT_LABELS). */
        List<MediaGroup> sortOptions;

        Section(int id, String title) {
            this.id = id;
            this.title = title;
        }
    }

    private ChannelPresenter mPresenter;

    private RecyclerView mGrid;
    private GridLayoutManager mLayoutManager;
    private VideoCardAdapter mAdapter;
    private TabLayout mTabs;
    private ProgressBar mProgressBar;
    private TextView mTitleView;
    /** The header holds a real channel name (from the card, or from the loaded videos). */
    private boolean mTitleFromCard;
    private ImageButton mBackButton;
    private MobileMiniPlayerController mMiniPlayer;
    private boolean mAnimateMiniFromPlayer;
    private SwipeRefreshLayout mSwipe;
    /** First page failed / came back empty (see {@link #showLoadFailure}). */
    private PageLoadState mLoadState;
    /** "Couldn't load more" row under the section whose next page failed. */
    private LoadMoreFailureAdapter mLoadMoreFooter;
    /** Section whose next page failed; its scroll-end paging is suspended until Try again. */
    private int mLoadMoreFailedSectionId = -1;
    /** Section the last next-page request was made for (a failure is reported without it). */
    private int mPagingSectionId = -1;
    /** Pull-to-refresh: re-select this tab when a section with this title comes back. */
    private String mRestoreSectionTitle;

    /** Sections in delivery order; iteration order == tab order. */
    private final Map<Integer, Section> mSections = new LinkedHashMap<>();
    /** NEWTUBE(shorts): sections arrived but the Shorts filter left nothing of them (#63). */
    private boolean mShortsEmptied;
    /** Group id of the section shown in the grid (its tab is selected). */
    private int mActiveSectionId = -1;
    private int mLastPaginationTriggerCount = -1;
    /** Guards against the tab-selected listener reacting to programmatic tab sync. */
    private boolean mSuppressTabCallback;
    /** NEWTUBE(shorts): onDestroy has begun - the presenter's teardown must not page on. */
    private boolean mTornDown;

    // NEWTUBE(channel-header)
    private ChannelHeaderViews mHeaderViews;
    /** The header of the load on screen has been asked for (once per load). */
    private boolean mHeaderRequested;
    private View mSortBar;
    private LinearLayout mSortChips;
    private EditText mSearchInput;
    private ImageButton mSearchButton;
    private ImageButton mSearchCloseButton;
    private boolean mSearchOpen;
    /** Tab to go back to when the search results tab closes. */
    private int mSearchReturnSectionId = -1;
    private Disposable mSortAction;
    private Disposable mSearchAction;
    private Disposable mSubscribeAction;

    @Override
    protected void onCreate(@Nullable Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);

        setContentView(R.layout.activity_mobile_channel);

        registerBackHandler(this::handleBack);

        bindViews();
        mMiniPlayer = new MobileMiniPlayerController(this,
                findViewById(R.id.mobile_channel_toolbar), findViewById(R.id.mobile_channel_tabs));
        mAnimateMiniFromPlayer = MiniPlayerBridge.completePendingNavigation();
        if (mAnimateMiniFromPlayer) {
            // The live card supplies the spatial transition from the watch page; suppress the
            // channel window's generic alpha so the two motions do not stack.
            overridePendingTransition(0, 0);
        }
        setupGrid();
        setupTabs();
        setupSwipeRefresh();
        setupHeader();

        mBackButton.setOnClickListener(v -> getOnBackPressedDispatcher().onBackPressed());

        mPresenter = ChannelPresenter.instance(this);

        applyChannelTitle();

        mPresenter.setView(this);
        mPresenter.onViewInitialized();
    }

    /**
     * Prefer the channel/author name (e.g. "Ibai") over the source item's own title (which, when
     * a channel is opened from a video, is that video's title). Mirrors the TV ChannelFragment
     * header (Helpers.firstNonNull(author, title)). NEWTUBE: a channel opened from a link has no
     * card; keep the default header until {@link #update} names it from the loaded videos.
     */
    private void applyChannelTitle() {
        Video channel = mPresenter != null ? mPresenter.getChannel() : null;
        String name = channel != null ? Helpers.firstNonNull(channel.getAuthor(), channel.getTitle()) : null;
        mTitleFromCard = name != null;
        mTitleView.setText(name != null ? name : getString(R.string.header_channels));
        updateAllowButton();
    }

    private android.widget.ImageButton mAllowButton;

    @Nullable
    private String channelIdOrNull() {
        Video channel = mPresenter != null ? mPresenter.getChannel() : null;
        return channel != null ? channel.channelId : null;
    }

    /** Productivity mode's "always show this channel" switch; shown once the channel id is known. */
    private void updateAllowButton() {
        String id = channelIdOrNull();
        if (mAllowButton == null || id == null) {
            return;
        }
        mAllowButton.setVisibility(android.view.View.VISIBLE);
        boolean allowed = com.newtube.mobile.productivity.ProductivityPrefs.getChannels(this).contains(id);
        if (allowed) {
            mAllowButton.setColorFilter(getColor(R.color.mobile_color_cast_active));
        } else {
            mAllowButton.clearColorFilter();
        }
    }

    private void toggleAllowedChannel() {
        String id = channelIdOrNull();
        if (id == null) {
            return;
        }
        java.util.Set<String> channels = com.newtube.mobile.productivity.ProductivityPrefs.getChannels(this);
        boolean added = channels.add(id);
        if (!added) {
            channels.remove(id);
        }
        com.newtube.mobile.productivity.ProductivityPrefs.setChannels(this, channels);
        updateAllowButton();
        com.newtube.mobile.ui.common.MobileSnackbar.show(this, added
                ? R.string.mobile_productivity_channel_allowed : R.string.mobile_productivity_channel_removed);
    }

    /** NEWTUBE: name a link-opened channel once its first videos arrive. */
    private void maybeNameFromVideos(@Nullable List<Video> videos) {
        if (mTitleFromCard || videos == null) {
            return;
        }
        List<String> authors = new ArrayList<>();
        for (Video video : videos) {
            if (video != null) {
                authors.add(video.getAuthor());
            }
        }
        String name = ChannelTitle.fromAuthors(authors);
        if (name != null) {
            mTitleFromCard = true;
            mTitleView.setText(name);
        }
    }

    private void bindViews() {
        mGrid = findViewById(R.id.mobile_channel_grid);
        // NEWTUBE(mini-inset): the last row can scroll clear of the docked mini-player card.
        com.newtube.mobile.ui.playback.MiniPlayerListInset.attach(findViewById(R.id.mobile_mini_player), mGrid);
        mTabs = findViewById(R.id.mobile_channel_tabs);
        mProgressBar = findViewById(R.id.mobile_channel_progress);
        mTitleView = findViewById(R.id.mobile_channel_title);
        mBackButton = findViewById(R.id.mobile_channel_back);
        mAllowButton = findViewById(R.id.mobile_channel_allow_button);
        mAllowButton.setOnClickListener(v -> toggleAllowedChannel());
        mSwipe = findViewById(R.id.mobile_channel_swipe);
        mLoadState = new PageLoadState(findViewById(R.id.mobile_page_load_state), this::retryFirstPage);
    }

    private void setupGrid() {
        mLayoutManager = new GridLayoutManager(this, computeSpanCount());
        mAdapter = new VideoCardAdapter(this::onVideoClicked, this::onVideoLongClicked);
        mLoadMoreFooter = new LoadMoreFailureAdapter(this::retryLoadMore);

        // Channel rows (rare here) span the whole grid width in multi-column layouts, and so does
        // the "Couldn't load more" row after the cards.
        mLayoutManager.setSpanSizeLookup(new GridLayoutManager.SpanSizeLookup() {
            @Override
            public int getSpanSize(int position) {
                return position >= mAdapter.getItemCount() || mAdapter.isFullSpan(position)
                        ? mLayoutManager.getSpanCount() : 1;
            }
        });

        mGrid.setHasFixedSize(true);
        mGrid.setItemViewCacheSize(8);
        mGrid.setLayoutManager(mLayoutManager);
        // Cards first, so grid positions below the footer are card positions.
        mGrid.setAdapter(new ConcatAdapter(mAdapter, mLoadMoreFooter));
        // Next cards' thumbnails decoded before they scroll in (no grey card + fade on a fling).
        com.newtube.mobile.ui.common.FeedThumbnailPreloader.attach(mGrid, mAdapter);
        mGrid.addOnScrollListener(new RecyclerView.OnScrollListener() {
            @Override
            public void onScrolled(@NonNull RecyclerView recyclerView, int dx, int dy) {
                // dy == 0: a layout pass changed the visible range, not the user.
                maybeTriggerPagination(dy != 0);
            }
        });
    }

    private void setupTabs() {
        mTabs.addOnTabSelectedListener(new TabLayout.OnTabSelectedListener() {
            @Override
            public void onTabSelected(TabLayout.Tab tab) {
                if (mSuppressTabCallback || !(tab.getTag() instanceof Integer)) {
                    return;
                }
                mActiveSectionId = (Integer) tab.getTag();
                mRestoreSectionTitle = null; // the user picked a tab; a refresh must not undo it
                showActiveSection(true);
                Section picked = mSections.get(mActiveSectionId);
                if (picked != null) {
                    picked.topUp.onUserAction(); // NEWTUBE(shorts)
                    picked.topUp.onShown();
                    topUpActiveIfShort();
                }
            }

            @Override
            public void onTabUnselected(TabLayout.Tab tab) { }

            @Override
            public void onTabReselected(TabLayout.Tab tab) {
                mGrid.scrollToPosition(0);
            }
        });
    }

    private void onVideoClicked(Video video) {
        if (mPresenter != null) {
            mPresenter.onVideoItemClicked(video);
        }
    }

    private boolean onVideoLongClicked(Video video) {
        if (mPresenter == null) {
            return false;
        }

        mPresenter.onVideoItemLongClicked(video);
        return true;
    }

    private void setupSwipeRefresh() {
        mSwipe.setColorSchemeColors(getResources().getColor(R.color.mobile_color_on_surface));
        mSwipe.setProgressBackgroundColorSchemeColor(com.newtube.mobile.ui.common.ThemeMode.color(this, R.attr.newtubeColorSurface));
        mSwipe.setOnRefreshListener(() -> {
            boolean hasContent = hasContent();
            Section active = mSections.get(mActiveSectionId);
            // The refresh rebuilds the tabs; land back on the one being read.
            mRestoreSectionTitle = hasContent && active != null ? active.title : null;

            if (mPresenter == null || !mPresenter.reload(hasContent)) {
                mSwipe.setRefreshing(false);
            }
        });
    }

    /** Failure state's Try again: the same first load, from a blank page. */
    private void retryFirstPage() {
        if (mPresenter != null) {
            mPresenter.reload(false);
        }
    }

    /** Footer's Try again: re-ask for the page that failed (its continuation key is unchanged). */
    private void retryLoadMore() {
        mLoadMoreFailedSectionId = -1;
        syncLoadMoreFooter();

        Section active = mSections.get(mActiveSectionId);
        Video anchor = active != null ? anchorOf(active) : null;
        if (anchor == null || mPresenter == null) {
            return;
        }

        mPagingSectionId = active.id;
        mLastPaginationTriggerCount = mAdapter.getItemCount();
        mPresenter.onScrollEnd(anchor);
    }

    /** The footer belongs to the section whose page failed; other tabs page normally. */
    private void syncLoadMoreFooter() {
        mLoadMoreFooter.setFailed(mLoadMoreFailedSectionId != -1 && mLoadMoreFailedSectionId == mActiveSectionId);
    }

    private boolean hasContent() {
        for (Section section : mSections.values()) {
            if (!section.videos.isEmpty()) {
                return true;
            }
        }

        return false;
    }

    private void hideLoadState() {
        mLoadState.hide();
        mGrid.setVisibility(View.VISIBLE);
    }

    private void maybeTriggerPagination(boolean userScroll) {
        Section active = mSections.get(mActiveSectionId);
        Video anchor = active != null ? anchorOf(active) : null;
        if (active == null || active.videos.isEmpty() || anchor == null || mPresenter == null) {
            return;
        }

        // Its next page failed: wait for Try again instead of re-firing on every scroll frame.
        if (mLoadMoreFailedSectionId == active.id) {
            return;
        }

        int lastVisible = mLayoutManager.findLastVisibleItemPosition();
        int itemCount = mAdapter.getItemCount();

        if (lastVisible == RecyclerView.NO_POSITION || itemCount == 0) {
            return;
        }

        if (lastVisible >= itemCount - SCROLL_END_THRESHOLD_ITEMS && itemCount != mLastPaginationTriggerCount) {
            if (userScroll) {
                active.topUp.onUserAction(); // NEWTUBE(shorts): the user asked for more
            } else if (!active.topUp.takeAutomatic(hasMore(anchor))) {
                return; // a layout pass, not the user: only within the top-up budget
            }
            mLastPaginationTriggerCount = itemCount;
            mPagingSectionId = active.id;
            // Continues the ACTIVE section; the continuation arrives as an ACTION_APPEND
            // VideoGroup with the same id and merges back into it.
            mPresenter.onScrollEnd(anchor);
        }
    }

    /** The video the section's next page continues from: the last of its group, Shorts included. */
    private static Video anchorOf(Section section) {
        List<Video> raw = section.group != null ? section.group.getVideos() : null;
        if (raw != null && !raw.isEmpty()) {
            return raw.get(raw.size() - 1);
        }
        return section.videos.isEmpty() ? null : section.videos.get(section.videos.size() - 1);
    }

    private static boolean hasMore(Video anchor) {
        return anchor != null && anchor.getGroup() != null && anchor.getGroup().getNextPageKey() != null;
    }

    /**
     * NEWTUBE(shorts): with its Shorts dropped the tab on screen may be too short to scroll, and
     * then nothing would ever ask for its next page: fetch it now, within the tab's
     * {@link FilteredPageTopUp} budget - only right after one of its pages landed (not after a
     * cancel or a failure) or when its tab is picked. Returns whether a page was asked for.
     */
    private boolean topUpActiveIfShort() {
        Section active = mSections.get(mActiveSectionId);
        Video anchor = active != null ? anchorOf(active) : null;
        if (active == null || anchor == null || mPresenter == null || mTornDown || isFinishing()
                || isDestroyed() || mLoadMoreFailedSectionId == active.id) {
            return false;
        }
        if (!active.topUp.take(active.videos.size(), hasMore(anchor))) {
            return false;
        }
        mPagingSectionId = active.id;
        com.liskovsoft.smartyoutubetv2.common.misc.NetPath.log("channel-topup section=" + active.id
                + " page=" + active.topUp.pages() + " items=" + active.videos.size());
        mPresenter.onScrollEnd(anchor);
        return true;
    }

    private int computeSpanCount() {
        return com.newtube.mobile.ui.common.MobileGrid.computeSpanCount(this);
    }

    /** Sync the TabLayout with the current sections (delivery order), keeping the selection. */
    private void rebuildTabs() {
        mSuppressTabCallback = true;

        // Add missing tabs / fix titles in place; section order only ever grows by append.
        int index = 0;
        for (Section section : mSections.values()) {
            String title = section.title != null && !section.title.isEmpty() ? section.title
                    : getString(ChannelTabShortcuts.isShortcutRow(section.videos) // NEWTUBE(#63)
                            ? R.string.mobile_channel_tab_more : R.string.mobile_channel_tab_videos);

            TabLayout.Tab tab = index < mTabs.getTabCount() ? mTabs.getTabAt(index) : null;
            if (tab == null) {
                tab = mTabs.newTab();
                mTabs.addTab(tab, false);
            }
            if (!(tab.getTag() instanceof Integer) || (Integer) tab.getTag() != section.id) {
                tab.setTag(section.id);
            }
            if (!title.contentEquals(tab.getText() != null ? tab.getText() : "")) {
                tab.setText(title);
            }

            if (section.id == mActiveSectionId && !tab.isSelected()) {
                tab.select();
            }
            index++;
        }
        while (mTabs.getTabCount() > mSections.size()) {
            mTabs.removeTabAt(mTabs.getTabCount() - 1);
        }

        // Tab bar only earns its space with 2+ sections; a single section shows as a plain feed.
        mTabs.setVisibility(mSections.size() > 1 ? View.VISIBLE : View.GONE);

        mSuppressTabCallback = false;
    }

    /** Push the active section's videos into the grid. */
    private void showActiveSection(boolean scrollToTop) {
        Section active = mSections.get(mActiveSectionId);
        mLastPaginationTriggerCount = -1;
        syncLoadMoreFooter();
        mAdapter.submitList(active != null ? new ArrayList<>(active.videos) : new ArrayList<>());
        if (scrollToTop) {
            mGrid.scrollToPosition(0);
        }
        syncSortBar(); // NEWTUBE(channel-header)
    }

    // ---------------------------------------------------------------------------------
    // NEWTUBE(channel-header): header, Subscribe, About, sort chips, search
    // ---------------------------------------------------------------------------------

    private void setupHeader() {
        mHeaderViews = new ChannelHeaderViews(this, this::onSubscribeClicked, this::openAbout);
        mHeaderViews.bind(null);

        mSortBar = findViewById(R.id.mobile_channel_sort);
        mSortChips = findViewById(R.id.mobile_channel_sort_chips);
        for (int i = 0; i < SORT_LABELS.length; i++) {
            mSortChips.addView(createSortChip(i));
        }

        mSearchInput = findViewById(R.id.mobile_channel_search_input);
        mSearchButton = findViewById(R.id.mobile_channel_search);
        mSearchCloseButton = findViewById(R.id.mobile_channel_search_close);
        mSearchButton.setOnClickListener(v -> openSearch());
        mSearchCloseButton.setOnClickListener(v -> closeSearch());
        mSearchInput.setOnEditorActionListener((v, actionId, event) -> {
            boolean enter = event != null && event.getKeyCode() == KeyEvent.KEYCODE_ENTER
                    && event.getAction() == KeyEvent.ACTION_DOWN;
            if (actionId == EditorInfo.IME_ACTION_SEARCH || enter) {
                submitSearch(mSearchInput.getText().toString());
                return true;
            }
            return false;
        });

        findViewById(R.id.mobile_channel_more).setOnClickListener(this::showMoreMenu);
    }

    @Nullable
    private String getChannelIdForRequests() {
        ChannelHeader header = mHeaderViews != null ? mHeaderViews.getBound() : null;
        if (header != null && header.getChannelId() != null) {
            return header.getChannelId();
        }
        return mPresenter != null ? mPresenter.getChannelId() : null;
    }

    /** The header comes with the page's own response: read it once that response has landed. */
    private void maybeBindHeader() {
        if (mHeaderRequested || mPresenter == null) {
            return;
        }
        mHeaderRequested = true;

        String channelId = mPresenter.getChannelId();
        ChannelHeader header = channelId != null ? contentService().getChannelHeader(channelId) : null;
        mHeaderViews.bind(header);
        if (header != null) {
            mTitleFromCard = true;
            mHeaderViews.setSubscribed(header.isSubscribed());
        }
        // Without a header the page cannot tell whether the channel is subscribed: no button,
        // rather than one that may say the opposite.
        mHeaderViews.setSubscribeAvailable(header != null && header.getChannelId() != null);
    }

    private void onSubscribeClicked() {
        ChannelHeader header = mHeaderViews.getBound();
        if (header == null || header.getChannelId() == null) {
            return;
        }
        setSubscription(header, !mHeaderViews.isSubscribed(), true);
    }

    /**
     * Signed in, on the account (and the phone's own list follows, as from the watch page); signed
     * out, the same call keeps the channel in the phone's own list (ActionsServiceWrapper ->
     * ChannelGroupServiceImpl), which the Subscriptions feed reads.
     */
    private void setSubscription(ChannelHeader header, boolean subscribe, boolean confirm) {
        String channelId = header.getChannelId();
        RxHelper.disposeActions(mSubscribeAction);
        mHeaderViews.setSubscribed(subscribe);
        mSubscribeAction = (subscribe
                ? YouTubeServiceManager.instance().getMediaItemService().subscribeObserve(channelId)
                : YouTubeServiceManager.instance().getMediaItemService().unsubscribeObserve(channelId))
                .subscribe(
                        unused -> { },
                        error -> Log.e(TAG, "Subscribe %s: %s", subscribe, error.getMessage()));

        if (!confirm) {
            return;
        }
        View tapped = findViewById(R.id.mobile_channel_toolbar_subscribe);
        com.newtube.mobile.ui.common.Haptics.click(tapped.getVisibility() == View.VISIBLE
                ? tapped : findViewById(R.id.mobile_channel_subscribe));
        String name = header.getTitle();
        String text;
        if (YouTubeSignInService.instance().isSigned() || TextUtils.isEmpty(name)) {
            text = TextUtils.isEmpty(name)
                    ? getString(subscribe ? R.string.mobile_subscribed : R.string.mobile_unsubscribed)
                    : getString(subscribe ? R.string.mobile_subscribed_to : R.string.mobile_unsubscribed_from, name);
        } else {
            text = getString(subscribe ? R.string.mobile_channel_subscribed_local : R.string.mobile_channel_unsubscribed_local, name);
        }
        MobileSnackbar.show(this, text, getString(R.string.mobile_undo), () -> {
            if (mHeaderViews.getBound() == header) {
                setSubscription(header, !subscribe, false);
            }
        });
    }

    private void openAbout() {
        ChannelHeader header = mHeaderViews.getBound();
        if (header != null && header.getChannelId() != null) {
            ChannelAboutSheet.show(this, header, this::shareChannel);
        }
    }

    @Nullable
    private String getChannelUrl() {
        ChannelHeader header = mHeaderViews.getBound();
        if (header != null && header.getChannelId() != null) {
            return ChannelAboutSheet.channelUrl(header);
        }
        String channelId = mPresenter != null ? mPresenter.getChannelId() : null;
        if (channelId == null) {
            return null;
        }
        return "https://www.youtube.com/" + (channelId.startsWith("@") ? channelId : "channel/" + channelId);
    }

    private void shareChannel() {
        String url = getChannelUrl();
        if (url == null) {
            return;
        }
        Intent intent = new Intent(Intent.ACTION_SEND);
        intent.setType("text/plain");
        intent.putExtra(Intent.EXTRA_TEXT, url);
        startActivity(Intent.createChooser(intent, getString(R.string.mobile_channel_share)));
    }

    private void showMoreMenu(View anchor) {
        PopupMenu menu = new PopupMenu(this, anchor);
        final int about = 1, share = 2, browser = 3;
        if (mHeaderViews.getBound() != null) {
            menu.getMenu().add(0, about, 0, R.string.mobile_channel_about);
        }
        menu.getMenu().add(0, share, 1, R.string.mobile_channel_share);
        menu.getMenu().add(0, browser, 2, R.string.mobile_channel_open_in_browser);
        menu.setOnMenuItemClickListener(item -> {
            if (item.getItemId() == about) {
                openAbout();
            } else if (item.getItemId() == share) {
                shareChannel();
            } else if (item.getItemId() == browser) {
                String url = getChannelUrl();
                if (url != null) {
                    Utils.openLinkExt(this, url);
                }
            }
            return true;
        });
        menu.show();
    }

    // --- Sort chips ---

    private TextView createSortChip(int index) {
        TextView chip = new TextView(this);
        chip.setText(SORT_LABELS[index]);
        chip.setTextSize(14);
        chip.setTypeface(android.graphics.Typeface.create("sans-serif-medium", android.graphics.Typeface.NORMAL));
        chip.setTextColor(androidx.core.content.ContextCompat.getColorStateList(this, R.color.mobile_channel_sort_chip_text));
        chip.setBackgroundResource(R.drawable.mobile_channel_sort_chip_bg);
        chip.setGravity(android.view.Gravity.CENTER);
        float density = getResources().getDisplayMetrics().density;
        int padding = Math.round(12 * density);
        chip.setPadding(padding, 0, padding, 0);
        chip.setMinHeight(Math.round(32 * density));
        LinearLayout.LayoutParams params = new LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.WRAP_CONTENT, Math.round(32 * density));
        params.setMarginEnd(Math.round(8 * density));
        chip.setLayoutParams(params);
        chip.setOnClickListener(v -> onSortChipTapped(index));
        return chip;
    }

    /** The chips show over a sortable tab (Videos, Live), never over search results. */
    private void syncSortBar() {
        Section active = mSections.get(mActiveSectionId);
        boolean show = active != null && active.id != SEARCH_SECTION_ID && ChannelTabKind.isSortable(active.kind);
        mSortBar.setVisibility(show ? View.VISIBLE : View.GONE);
        if (show) {
            selectSortChip(active.sortIndex);
        }
    }

    private void selectSortChip(int index) {
        for (int i = 0; i < mSortChips.getChildCount(); i++) {
            mSortChips.getChildAt(i).setSelected(i == index);
        }
    }

    /**
     * Reloads the tab in YouTube's order for that chip (its WEB tab's chip, continued), into the same
     * section: its next pages then continue that order. The cards stay until the new order lands.
     */
    private void onSortChipTapped(int index) {
        Section active = mSections.get(mActiveSectionId);
        String channelId = getChannelIdForRequests();
        if (active == null || channelId == null || !ChannelTabKind.isSortable(active.kind) || index == active.sortIndex) {
            return;
        }

        RxHelper.disposeActions(mSortAction);
        selectSortChip(index);
        mProgressBar.setVisibility(View.VISIBLE);

        final Section section = active;
        ContentService service = contentService();
        Observable<List<MediaGroup>> options = section.sortOptions != null
                ? Observable.just(section.sortOptions)
                : (ChannelTabKind.LIVE.equals(section.kind)
                        ? service.getChannelLiveSortingOptionsObserve(channelId)
                        : service.getChannelSortingOptionsObserve(channelId));

        mSortAction = options
                .<MediaGroup>flatMap(list -> {
                    if (index >= list.size() || list.get(index) == null) {
                        return Observable.<MediaGroup>error(new IllegalStateException("No sort option " + index + " of " + list.size()));
                    }
                    section.sortOptions = list;
                    return service.continueGroupObserve(list.get(index));
                })
                .subscribe(
                        mediaGroup -> onSorted(section, index, mediaGroup),
                        error -> {
                            Log.e(TAG, "Sort: %s", error.getMessage());
                            onSortFailed(section);
                        },
                        () -> mProgressBar.setVisibility(View.GONE));
    }

    private void onSorted(Section section, int index, MediaGroup mediaGroup) {
        mProgressBar.setVisibility(View.GONE);
        if (mSections.get(section.id) != section) {
            return; // the page reloaded meanwhile: its tabs start on Latest again
        }
        if (mediaGroup == null || mediaGroup.getMediaItems() == null || mediaGroup.getMediaItems().isEmpty()) {
            onSortFailed(section);
            return;
        }

        section.sortIndex = index; // carried into the replacing section (update, ACTION_REPLACE)
        VideoGroup sorted = VideoGroup.from(mediaGroup);
        sorted.setId(section.id);
        sorted.setTitle(section.title);
        sorted.setAction(VideoGroup.ACTION_REPLACE);
        mLoadMoreFailedSectionId = -1;
        update(sorted);
        if (section.id == mActiveSectionId) {
            mGrid.scrollToPosition(0);
        }
    }

    private void onSortFailed(Section section) {
        mProgressBar.setVisibility(View.GONE);
        if (section.id == mActiveSectionId) {
            selectSortChip(section.sortIndex);
        }
        MobileSnackbar.show(this, R.string.mobile_channel_sort_error);
    }

    // --- Search in the channel ---

    private void openSearch() {
        mSearchOpen = true;
        mHeaderViews.setSearching(true);
        mSearchInput.setVisibility(View.VISIBLE);
        mSearchButton.setVisibility(View.GONE);
        mSearchCloseButton.setVisibility(View.VISIBLE);
        findViewById(R.id.mobile_channel_more).setVisibility(View.GONE);
        mSearchInput.requestFocus();
        InputMethodManager imm = (InputMethodManager) getSystemService(INPUT_METHOD_SERVICE);
        if (imm != null) {
            imm.showSoftInput(mSearchInput, InputMethodManager.SHOW_IMPLICIT);
        }
    }

    private void hideKeyboard() {
        InputMethodManager imm = (InputMethodManager) getSystemService(INPUT_METHOD_SERVICE);
        if (imm != null) {
            imm.hideSoftInputFromWindow(mSearchInput.getWindowToken(), 0);
        }
    }

    private void submitSearch(String text) {
        String query = text != null ? text.trim() : "";
        String channelId = getChannelIdForRequests();
        if (query.isEmpty() || channelId == null) {
            return;
        }
        hideKeyboard();
        mSearchInput.clearFocus();

        RxHelper.disposeActions(mSearchAction);
        mProgressBar.setVisibility(View.VISIBLE);
        mSearchAction = contentService().getChannelSearchObserve(channelId, query).subscribe(
                this::showSearchResults,
                error -> {
                    Log.e(TAG, "Channel search: %s", error.getMessage());
                    mProgressBar.setVisibility(View.GONE);
                    MobileSnackbar.show(this, R.string.mobile_refresh_error);
                },
                () -> mProgressBar.setVisibility(View.GONE));
    }

    /** The results open as the last tab, "Results"; a new search replaces it. */
    private void showSearchResults(MediaGroup mediaGroup) {
        mProgressBar.setVisibility(View.GONE);
        if (!mSearchOpen) {
            return;
        }

        VideoGroup results = VideoGroup.from(mediaGroup);
        if (results.isEmpty()) {
            MobileSnackbar.show(this, R.string.mobile_channel_search_nothing);
            return;
        }

        if (mActiveSectionId != SEARCH_SECTION_ID) {
            mSearchReturnSectionId = mActiveSectionId;
        }
        mSections.remove(SEARCH_SECTION_ID);
        results.setId(SEARCH_SECTION_ID);
        results.setTitle(getString(R.string.mobile_channel_search_results));
        results.setAction(VideoGroup.ACTION_REPLACE);
        mActiveSectionId = SEARCH_SECTION_ID;
        update(results);

        if (!mSections.containsKey(SEARCH_SECTION_ID)) {
            // Only Shorts came back (the phone leaves Shorts out).
            restoreAfterSearch();
            MobileSnackbar.show(this, R.string.mobile_channel_search_nothing);
            return;
        }
        rebuildTabs();
        showActiveSection(true);
    }

    private void closeSearch() {
        RxHelper.disposeActions(mSearchAction);
        mSearchOpen = false;
        hideKeyboard();
        mSearchInput.setText("");
        mSearchInput.setVisibility(View.GONE);
        mSearchCloseButton.setVisibility(View.GONE);
        mSearchButton.setVisibility(View.VISIBLE);
        findViewById(R.id.mobile_channel_more).setVisibility(View.VISIBLE);
        mHeaderViews.setSearching(false);
        mProgressBar.setVisibility(View.GONE);

        if (mSections.remove(SEARCH_SECTION_ID) != null) {
            restoreAfterSearch();
        }
        mSearchReturnSectionId = -1;
    }

    private void restoreAfterSearch() {
        mSections.remove(SEARCH_SECTION_ID);
        mActiveSectionId = mSections.containsKey(mSearchReturnSectionId) ? mSearchReturnSectionId
                : (mSections.isEmpty() ? -1 : mSections.keySet().iterator().next());
        rebuildTabs();
        showActiveSection(true);
    }

    private static ContentService contentService() {
        return YouTubeServiceManager.instance().getContentService();
    }

    // ---------------------------------------------------------------------------------
    // Lifecycle
    // ---------------------------------------------------------------------------------

    @Override
    protected void onResume() {
        super.onResume();

        // REORDER_TO_FRONT may reuse an existing channel Activity, bypassing onCreate entirely.
        // Complete a watch-page channel handoff here as well so that path still becomes mini mode.
        if (MiniPlayerBridge.completePendingNavigation()) {
            mAnimateMiniFromPlayer = true;
            overridePendingTransition(0, 0);
        }

        if (mPresenter != null) {
            mPresenter.onViewResumed();
        }
        // Last-resumed host wins: a video opened from this channel minimizes back onto it.
        MiniPlayerBridge.registerMiniHost(this);
        if (mMiniPlayer != null) {
            mMiniPlayer.sync(mAnimateMiniFromPlayer);
            mAnimateMiniFromPlayer = false;
        }
    }

    @Override
    public boolean prepareMiniPlayerForHandoff(Runnable onDrawn) {
        return mMiniPlayer != null && mMiniPlayer.prepareForHandoff(onDrawn);
    }

    @Override
    public Class<?> getMiniHostViewClass() {
        return ChannelView.class;
    }

    @Override
    public int getMiniCardBottomOffsetPx() {
        // Overlay card (mobile_mini_player_overlay.xml) sits flush at the content bottom.
        return 0;
    }

    @Override
    protected void onPause() {
        // NEWTUBE(motion): a docked card stays up frozen until the player covers it.
        if (mMiniPlayer != null) {
            mMiniPlayer.onHostPause();
        }
        super.onPause();

        if (mPresenter != null) {
            mPresenter.onViewPaused();
        }
    }

    @Override
    protected void onStop() {
        super.onStop();
        if (mMiniPlayer != null) {
            mMiniPlayer.onHostStop();
        }
    }

    @Override
    protected void onDestroy() {
        MiniPlayerBridge.unregisterMiniHost(this);
        mTornDown = true;
        RxHelper.disposeActions(mSortAction, mSearchAction, mSubscribeAction);

        if (mPresenter != null && mPresenter.getView() == this) {
            mPresenter.onViewDestroyed();
        }

        super.onDestroy();
    }

    private void handleBack() {
        if (mSearchOpen) {
            closeSearch(); // NEWTUBE(channel-header): Back closes the search first
            return;
        }

        if (mPresenter != null && mPresenter.getView() == this) {
            mPresenter.onFinish();
        }

        finish();
    }

    @Override
    public void onConfigurationChanged(Configuration newConfig) {
        super.onConfigurationChanged(newConfig);

        if (mLayoutManager != null) {
            mLayoutManager.setSpanCount(
                    com.newtube.mobile.ui.common.MobileGrid.computeSpanCount(newConfig));
        }
    }

    // ---------------------------------------------------------------------------------
    // ChannelView
    // ---------------------------------------------------------------------------------

    @Override
    public void update(VideoGroup group) {
        if (group == null) {
            return;
        }

        runOnUiThread(() -> {
            int id = group.getId();
            Section section = mSections.get(id);
            boolean isNewSection = section == null;
            List<Video> shown = com.newtube.mobile.productivity.ProductivityFilter.filter(ShortsFilter.withoutShorts(group.getVideos())); // NEWTUBE(shorts)
            boolean content = group.getAction() != VideoGroup.ACTION_REMOVE && group.getAction() != VideoGroup.ACTION_SYNC;
            int shortsDropped = (group.getVideos() != null ? group.getVideos().size() : 0)
                    - (shown != null ? shown.size() : 0);
            mShortsEmptied |= content && shortsDropped > 0;
            // ...and no Shorts tab: the channel's Shorts section (emptied here, or already by the
            // service under a stored "Hide shorts from a channel") never becomes a tab. Any other
            // section keeps its tab while it has more to load, even if this page was all Shorts
            // (its last Short is the next page's anchor); one with nothing now and nothing more to
            // load, or nothing to continue from, is left out.
            if (isNewSection && content && (shown == null || shown.isEmpty())
                    && (ShortsFilter.isShortsSection(group.getTitle(), getString(R.string.header_shorts), group.getVideos())
                        || group.getNextPageKey() == null || group.isEmpty())) {
                return;
            }

            if (content) {
                maybeNameFromVideos(group.getVideos());
            }

            switch (group.getAction()) {
                case VideoGroup.ACTION_REPLACE:
                    Section previous = section;
                    section = new Section(id, group.getTitle());
                    section.videos.addAll(shown);
                    if (previous != null) {
                        // NEWTUBE(channel-header): a sorted tab stays the same tab, in its new order.
                        section.kind = previous.kind;
                        section.sortIndex = previous.sortIndex;
                        section.sortOptions = previous.sortOptions;
                    } else {
                        section.kind = kindOf(group);
                    }
                    mSections.put(id, section);
                    break;
                case VideoGroup.ACTION_REMOVE:
                    if (section != null) {
                        section.videos.removeAll(group.getVideos());
                    }
                    break;
                case VideoGroup.ACTION_SYNC:
                    if (section != null) {
                        syncVideos(section, group.getVideos());
                    }
                    // NEWTUBE(#45): a SYNC item was mutated in place (Original titles, DeArrow),
                    // so submitList() sees the same objects and never rebinds - rebind it here.
                    mAdapter.refreshItems(group.getVideos());
                    break;
                case VideoGroup.ACTION_PREPEND:
                    if (section == null) {
                        section = new Section(id, group.getTitle());
                        section.kind = kindOf(group);
                        mSections.put(id, section);
                    }
                    section.videos.addAll(0, shown);
                    break;
                case VideoGroup.ACTION_APPEND:
                default:
                    if (section == null) {
                        section = new Section(id, group.getTitle());
                        section.kind = kindOf(group);
                        mSections.put(id, section);
                    } else if ((section.title == null || section.title.isEmpty()) && group.getTitle() != null) {
                        section.title = group.getTitle();
                    }
                    appendNew(section, shown);
                    break;
            }

            if (content && section != null) {
                section.group = group; // NEWTUBE(shorts): the next page's anchor
                section.topUp.onPageLanded(shortsDropped);
            }

            // A SYNC/REMOVE for an unknown section (e.g. the just-watched video's position
            // sync arriving on resume before any section loaded) must not touch the map —
            // guard the empty case or iterator().next() throws.
            if (mSections.isEmpty()) {
                return;
            }

            // Pull-to-refresh rebuilt the sections: the tab that was being read wins again.
            if (isNewSection && mRestoreSectionTitle != null && mSections.containsKey(id)
                    && mRestoreSectionTitle.equals(mSections.get(id).title)) {
                mActiveSectionId = id;
                mRestoreSectionTitle = null;
            }

            // First section to arrive becomes the visible one.
            if (mActiveSectionId == -1 || !mSections.containsKey(mActiveSectionId)) {
                mActiveSectionId = mSections.keySet().iterator().next();
            }

            if (hasContent()) {
                hideLoadState();
                maybeBindHeader(); // NEWTUBE(channel-header): it came with these rows
            }

            rebuildTabs();

            if (id == mActiveSectionId) {
                showActiveSection(false);
            } else {
                syncSortBar();
            }
        });
    }

    /** NEWTUBE(channel-header): the channel tab a TV shelf opens ("videos", "streams"...). */
    @Nullable
    private static String kindOf(VideoGroup group) {
        return group.getMediaGroup() != null ? ChannelTabKind.of(group.getMediaGroup().getParams()) : null;
    }

    private void appendNew(Section section, List<Video> videos) {
        for (Video video : videos) {
            if (!section.videos.contains(video)) {
                section.videos.add(video);
            }
        }
    }

    private void syncVideos(Section section, List<Video> videos) {
        for (Video video : videos) {
            int idx = section.videos.indexOf(video);
            if (idx >= 0) {
                section.videos.set(idx, video);
            }
        }
    }

    @Override
    public void setPosition(int index) {
        runOnUiThread(() -> {
            if (index >= 0 && index < mTabs.getTabCount()) {
                TabLayout.Tab tab = mTabs.getTabAt(index);
                if (tab != null) {
                    tab.select(); // routes through the listener -> shows that section
                }
            }
        });
    }

    @Override
    public void clear() {
        runOnUiThread(() -> {
            mSections.clear();
            mShortsEmptied = false;
            mActiveSectionId = -1;
            mLastPaginationTriggerCount = -1;
            mLoadMoreFailedSectionId = -1;
            mPagingSectionId = -1;
            // NEWTUBE(channel-header): the fresh rows bring a fresh header (and subscribed state).
            mHeaderRequested = false;
            RxHelper.disposeActions(mSortAction);
            if (mSearchOpen) {
                closeSearch();
            }
            if (!mSwipe.isRefreshing()) {
                mRestoreSectionTitle = null; // only a refresh's own clear carries the tab over
                mHeaderViews.bind(null); // another channel opened into this page
                mHeaderViews.setSubscribeAvailable(false);
                applyChannelTitle(); // NEWTUBE: another channel opened into this page
            }
            mSuppressTabCallback = true;
            mTabs.removeAllTabs();
            mTabs.setVisibility(View.GONE);
            mSuppressTabCallback = false;
            syncLoadMoreFooter();
            mAdapter.submitList(new ArrayList<>());
            hideLoadState();
        });
    }

    @Override
    public void showProgressBar(boolean show) {
        runOnUiThread(() -> {
            if (!show && topUpActiveIfShort()) {
                return; // NEWTUBE(shorts): another page is on its way - still loading
            }
            // Pull-to-refresh draws its own spinner; don't stack the centered one over it.
            mProgressBar.setVisibility(show && !mSwipe.isRefreshing() ? View.VISIBLE : View.GONE);
            if (!show) {
                mSwipe.setRefreshing(false);
                showEmptyIfShortsLeftNothing();
            }
        });
    }

    /**
     * NEWTUBE(shorts): the page loaded, but the Shorts filter left no card in any tab (a channel of
     * only Shorts, or a Shorts list reached some other way) - the empty state, never a blank page
     * (#63). ShortsFilter drops the tiles that lead to a Shorts list; this is the safety net.
     */
    private void showEmptyIfShortsLeftNothing() {
        if (mShortsEmptied && !hasContent() && !mLoadState.isShowing()) {
            mGrid.setVisibility(View.GONE);
            mLoadState.show(LoadFailure.EMPTY);
        }
    }

    /**
     * NEWTUBE(page-load-errors): the first load put nothing on screen. Rows still on screen (a
     * pull-to-refresh that failed) stay - stale rows beat a full-page error, as on Home - with a
     * snackbar saying the refresh failed. Otherwise the grid gives way to the Home-style empty
     * state with Try again.
     */
    @Override
    public void showLoadFailure(int state) {
        runOnUiThread(() -> {
            mSwipe.setRefreshing(false);
            mProgressBar.setVisibility(View.GONE);
            mRestoreSectionTitle = null;

            if (hasContent()) {
                if (state != LoadFailure.EMPTY) {
                    Snackbar.make(findViewById(android.R.id.content),
                            state == LoadFailure.NO_CONNECTION
                                    ? R.string.mobile_empty_no_connection : R.string.mobile_refresh_error,
                            Snackbar.LENGTH_SHORT).show();
                }
                return;
            }

            mGrid.setVisibility(View.GONE);
            mLoadState.show(state);
        });
    }

    /** NEWTUBE(page-load-errors): a next page failed - footer row with Try again, rows stay. */
    @Override
    public void showLoadMoreFailure() {
        runOnUiThread(() -> {
            mLoadMoreFailedSectionId = mPagingSectionId != -1 ? mPagingSectionId : mActiveSectionId;
            syncLoadMoreFooter();
        });
    }
}
