package com.aethertube.app

import android.app.Activity
import android.content.Context
import android.os.SystemClock
import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.FastOutSlowInEasing
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.tween
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.gestures.snapping.rememberSnapFlingBehavior
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.asPaddingValues
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBars
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.grid.GridCells
import androidx.compose.foundation.lazy.grid.LazyVerticalGrid
import androidx.compose.foundation.lazy.grid.rememberLazyGridState
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.CloudOff
import androidx.compose.material.icons.rounded.NotificationsActive
import androidx.compose.material.icons.rounded.Verified
import androidx.compose.material.icons.rounded.Notifications
import androidx.compose.material.icons.rounded.NotificationsOff
import androidx.compose.material.icons.rounded.NotificationsPaused
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.Stable
import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.mutableStateMapOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.compose.runtime.withFrameMillis
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.blur
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.layout.onGloballyPositioned
import androidx.compose.ui.layout.positionInParent
import androidx.compose.ui.layout.ContentScale
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.core.view.WindowCompat
import coil.compose.AsyncImage
import coil.compose.AsyncImagePainter
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.launch
import kotlin.math.roundToInt

val LocalChannelOpener = staticCompositionLocalOf<(String) -> Unit> { {} }

enum class ChannelSort(val label: String) {
    LATEST("Latest"),
    POPULAR("Popular"),
    OLDEST("Oldest"),
}

@Composable
private fun ChannelSortChips(
    selected: ChannelSort,
    onSelect: (ChannelSort) -> Unit,
    modifier: Modifier = Modifier,
) {
    val isDark = isDarkTheme()
    val isAmoled = ThemeSettings.mode == "amoled"
    LazyRow(
        modifier = modifier
            .fillMaxWidth()
            .padding(horizontal = 16.dp, vertical = 6.dp),
        horizontalArrangement = Arrangement.spacedBy(8.dp),
    ) {
        items(ChannelSort.entries) { s ->
            val isSelected = s == selected
            Box(
                modifier = Modifier
                    .clip(RoundedCornerShape(9.dp))
                    .background(
                        if (isSelected) (if (isDark || isAmoled) Color.White else Color.Black)
                        else (if (isDark || isAmoled) Mix.Chip else Color(0xFFF0F0F0))
                    )
                    .pressable(pressedScale = 0.94f) { onSelect(s) }
                    .padding(horizontal = 14.dp, vertical = 7.dp),
                contentAlignment = Alignment.Center,
            ) {
                Text(
                    s.label,
                    color = if (isSelected) (if (isDark || isAmoled) Color.Black else Color.White)
                    else (if (isDark || isAmoled) Color.White else Color(0xFF0F0F0F)),
                    fontWeight = FontWeight.Bold,
                    fontSize = 14.sp,
                )
            }
        }
    }
}

enum class ChannelTab(val label: String) {
    Home("Home"),
    Videos("Videos"),
    Shorts("Shorts"),
    Live("Live"),
    Playlists("Playlists"),
    Community("Community"),
}

/** Settings > Appearance: whether the channel Home "Latest" grid drifts on its own. */
object ChannelHomeSettings {
    private const val KEY = "autoscroll_latest"
    private var prefs: android.content.SharedPreferences? = null

    var autoScrollLatest by mutableStateOf(true)
        private set

    fun init(context: Context) {
        prefs = context.getSharedPreferences("channel", Context.MODE_PRIVATE)
        autoScrollLatest = prefs?.getBoolean(KEY, true) == true
    }

    fun set(on: Boolean) {
        autoScrollLatest = on
        prefs?.edit()?.putBoolean(KEY, on)?.apply()
    }
}

/** One tile of the channel Home "Latest" grid. */
sealed interface LatestEntry {
    data class Vid(val v: VideoItem, val short: Boolean) : LatestEntry
    data class Pl(val p: ChannelPlaylistCard) : LatestEntry
}

private fun buildLatestEntries(state: ChannelState): List<LatestEntry> {
    val out = ArrayList<LatestEntry>(12)
    val vids = state.videos.take(9).map { LatestEntry.Vid(it, false) }
    val shorts = state.shorts.take(2).map { LatestEntry.Vid(it, true) }
    val playlist = state.home?.homePlaylists?.firstOrNull()?.let { LatestEntry.Pl(it) }
    val podcast = state.home?.shelves
        ?.firstOrNull { s -> s.title.contains("podcast", ignoreCase = true) || s.title.contains("पॉडकास्ट") }
        ?.videos?.firstOrNull()?.let { LatestEntry.Vid(it, false) }

    val order = ArrayList<LatestEntry?>(13)
    order.add(vids.getOrNull(0)); order.add(vids.getOrNull(1)); order.add(shorts.getOrNull(0))
    order.add(vids.getOrNull(2)); order.add(vids.getOrNull(3)); order.add(playlist)
    order.add(vids.getOrNull(4)); order.add(vids.getOrNull(5)); order.add(shorts.getOrNull(1))
    order.add(vids.getOrNull(6)); order.add(vids.getOrNull(7)); order.add(podcast)
    order.add(vids.getOrNull(8))
    order.forEach { e -> if (out.size < 12 && e != null) out.add(e) }
    return out
}

@Stable
class ChannelState(val url: String, private val scope: CoroutineScope) {
    var details by mutableStateOf<ChannelDetails?>(null)
        private set
    var videos by mutableStateOf<List<VideoItem>>(emptyList())
        private set
    var sort by mutableStateOf(ChannelSort.LATEST)
        private set
    // Unsorted page order as it arrives from the Videos tab; the visible list is
    // re-derived from it whenever the sort changes.
    private var rawVideos: List<VideoItem> = emptyList()
    var sortPaging = false
    var loading by mutableStateOf(true)
        private set
    var error by mutableStateOf<String?>(null)
        private set
    var subscribed by mutableStateOf<Boolean?>(null)
        private set
    var activeTab by mutableStateOf(ChannelTab.Videos)
        private set
    var liveVideos by mutableStateOf<List<VideoItem>>(emptyList())
        private set
    var liveLoading by mutableStateOf(false)
        private set
    var shorts by mutableStateOf<List<VideoItem>>(emptyList())
        private set
    var shortsLoading by mutableStateOf(false)
        private set
    var communityPosts by mutableStateOf<List<CommunityPost>>(emptyList())
        private set
    var communityLoading by mutableStateOf(false)
        private set
    var home by mutableStateOf<ChannelHomeData?>(null)
        private set
    var playlists by mutableStateOf<List<ChannelPlaylistCard>>(emptyList())
        private set
    var playlistsLoading by mutableStateOf(false)
        private set
    private var playlistsNext: String? = null
    private var playlistsLoaded = false
    var hasMorePlaylists: Boolean = false
        private set

    private var next: String? = null
    private var shortsNext: String? = null
    val hasMore get() = next != null

    init { load() }

    fun selectTab(tab: ChannelTab) {
        activeTab = tab
        when (tab) {
            ChannelTab.Shorts -> if (shorts.isEmpty() && !shortsLoading) loadShorts()
            ChannelTab.Live -> if (liveVideos.isEmpty() && !liveLoading) loadLive()
            ChannelTab.Community -> if (communityPosts.isEmpty() && !communityLoading) loadCommunity()
            ChannelTab.Playlists -> if (playlists.isEmpty() && !playlistsLoading) loadPlaylists()
            else -> {}
        }
    }

    /** Tabs this channel actually has data for. */
    fun visibleTabs(): List<ChannelTab> {
        val h = home
        val d = details
        val tabs = ArrayList<ChannelTab>(6)
        val homeHasSections = h != null && (
            h.shelves.isNotEmpty() || h.homePlaylists.isNotEmpty() || h.suggested.isNotEmpty()
        )
        if (homeHasSections) tabs.add(ChannelTab.Home)
        val titles = h?.tabTitles.orEmpty()
        if (titles.isNotEmpty()) {
            if (titles.any { it.equals("Videos", true) }) tabs.add(ChannelTab.Videos)
            if (titles.any { it.equals("Shorts", true) }) tabs.add(ChannelTab.Shorts)
            if (titles.any { it.equals("Live", true) }) tabs.add(ChannelTab.Live)
            if (titles.any { it.equals("Playlists", true) }) tabs.add(ChannelTab.Playlists)
            if (titles.any { it.equals("Posts", true) }) tabs.add(ChannelTab.Community)
        } else {
            if (d?.videosTab != null || videos.isNotEmpty()) tabs.add(ChannelTab.Videos)
            tabs.add(ChannelTab.Shorts)
            if (d?.liveTab != null) tabs.add(ChannelTab.Live)
        }
        if (ChannelTab.Videos !in tabs) tabs.add(ChannelTab.Videos)
        return tabs
    }

    fun load() {
        loading = true
        error = null
        scope.launch {
            runCatching { YouTube.channel(url) }
                .onSuccess { base ->
                    var d = base
                    details = d
                    if (Account.signedIn) launch {
                        val st = runCatching { InnerTube.channelSubscribed(d.id) }.getOrNull()
                        subscribed = st
                        Subs.seed(d.id, st)
                    }
                    launch {
                        home = runCatching { InnerTube.channelHome(d.id) }.getOrNull()
                        activeTab = visibleTabs().firstOrNull() ?: ChannelTab.Videos
                        // The Latest grid mixes Shorts in, so pull them with the page.
                        if (visibleTabs().contains(ChannelTab.Shorts) && shorts.isEmpty()) loadShorts()
                        loadPlaylists()
                    }
                    runCatching { YouTube.channelVideos(d, null) }
                        .onSuccess { p ->
                            rawVideos = p.videos
                            videos = applySort(rawVideos)
                            next = p.next
                            p.channelHeader?.let { d = d.withHeader(it) }
                            details = d
                        }
                        .onFailure {
                            details = d
                            error = YouTube.friendlyError(it)
                        }
                }
                .onFailure { error = YouTube.friendlyError(it) }
            loading = false
        }
    }

    fun loadPlaylists() {
        val d = details ?: return
        if (playlistsLoading || playlistsLoaded) return
        playlistsLoading = true
        scope.launch {
            val params = home?.tabParams?.get("Playlists")
            if (params != null) {
                runCatching { InnerTube.channelPlaylists(d.id, params, null) }
                    .onSuccess { (cards, cont) ->
                        playlists = cards
                        playlistsNext = cont
                        hasMorePlaylists = cont != null
                    }
            }
            playlistsLoaded = true
            playlistsLoading = false
        }
    }

    fun loadMorePlaylists() {
        val d = details ?: return
        val page = playlistsNext ?: return
        if (playlistsLoading) return
        playlistsLoading = true
        scope.launch {
            runCatching { InnerTube.channelPlaylists(d.id, home?.tabParams?.get("Playlists"), page) }
                .onSuccess { (cards, cont) ->
                    val seen = playlists.mapTo(HashSet()) { it.id }
                    playlists = playlists + cards.filter { seen.add(it.id) }
                    playlistsNext = cont
                    hasMorePlaylists = cont != null
                }
            playlistsLoading = false
        }
    }

    fun loadLive() {
        val d = details ?: return
        liveLoading = true
        scope.launch {
            runCatching { YouTube.channelLive(d, null) }
                .onSuccess { p ->
                    liveVideos = p.videos.ifEmpty { videos.filter { it.isLive } }
                }
                .onFailure {
                    liveVideos = videos.filter { it.isLive }
                }
            liveLoading = false
        }
    }

    fun loadShorts() {
        val d = details ?: return
        if (shortsLoading) return
        shortsLoading = true
        scope.launch {
            runCatching { YouTube.channelShorts(d, null) }
                .onSuccess { p ->
                    shorts = p.videos
                    shortsNext = p.next
                }
            shortsLoading = false
        }
    }

    fun loadMoreShorts() {
        val d = details ?: return
        val page = shortsNext ?: return
        if (shortsLoading) return
        shortsLoading = true
        scope.launch {
            runCatching { YouTube.channelShorts(d, page) }
                .onSuccess { p ->
                    val seen = shorts.mapTo(HashSet()) { it.id }
                    shorts = shorts + p.videos.filter { seen.add(it.id) }
                    shortsNext = p.next
                }
            shortsLoading = false
        }
    }

    fun loadCommunity() {
        val d = details ?: return
        communityLoading = true
        scope.launch {
            runCatching { YouTube.channelCommunity(d, null) }
                .onSuccess { p ->
                    communityPosts = p.posts
                }
                .onFailure {
                    communityPosts = emptyList()
                }
            communityLoading = false
        }
    }

    fun loadMore() {
        val d = details ?: return
        val page = next ?: return
        if (loading || sortPaging) return
        loading = true
        scope.launch {
            runCatching { YouTube.channelVideos(d, page) }
                .onSuccess { p ->
                    val seen = rawVideos.mapTo(HashSet()) { it.id }
                    rawVideos = rawVideos + p.videos.filter { seen.add(it.id) }
                    videos = applySort(rawVideos)
                    next = p.next
                }
            loading = false
        }
    }

    private fun applySort(list: List<VideoItem>): List<VideoItem> = when (sort) {
        ChannelSort.LATEST -> list
        ChannelSort.POPULAR -> list.sortedByDescending { it.views }
        ChannelSort.OLDEST -> list.asReversed()
    }

    /**
     * Latest keeps the endpoint's default order. Popular and Oldest re-sort what
     * is loaded and keep paginating in the background (capped) so the whole
     * channel is really sorted, not just the first page. The choice lives on the
     * channel page, not app-wide.
     */
    fun selectSort(s: ChannelSort) {
        if (s == sort) return
        sort = s
        videos = applySort(rawVideos)
        val d = details ?: return
        if (s == ChannelSort.LATEST || sortPaging || next == null) return
        sortPaging = true
        scope.launch {
            var page: String? = next
            var pages = 0
            while (page != null && pages < 12 && s == sort) {
                val res = runCatching { YouTube.channelVideos(d, page) }.getOrNull() ?: break
                val seen = rawVideos.mapTo(HashSet()) { it.id }
                val fresh = res.videos.filter { seen.add(it.id) }
                next = res.next
                if (fresh.isEmpty()) break
                rawVideos = rawVideos + fresh
                videos = applySort(rawVideos)
                page = res.next
                pages++
            }
            sortPaging = false
        }
    }

    fun toggleSubscribe(onError: (String) -> Unit, onSignInNeeded: () -> Unit = {}) {
        val id = details?.id ?: return
        if (!Account.signedIn) { onSignInNeeded(); return }
        // ONE shared state: the shared answer wins over this page's own parse,
        // so the player pill and this bar can never disagree again.
        val before = Subs.known(id) ?: subscribed ?: false
        subscribed = !before
        scope.launch {
            val now = Subs.toggle(id)
            if (now == null) {
                subscribed = before
                onError("Couldn't update your subscription.")
            } else {
                subscribed = now
            }
        }
    }
}

@Composable
fun ChannelScreen(
    state: ChannelState,
    contentPadding: PaddingValues,
    onBack: () -> Unit,
    onOpen: (VideoItem) -> Unit,
    onOpenShort: (VideoItem) -> Unit,
    onMessage: (String) -> Unit,
    onSignIn: () -> Unit = {},
    onOpenPlaylist: (PlaylistRef) -> Unit = {},
    onListen: (VideoItem) -> Unit = {},
    playerHasVideo: Boolean = false,
) {
    val c = MaterialTheme.colorScheme
    val list = rememberLazyListState()
    val reduced = rememberReducedMotion()
    val view = LocalView.current

    // White status bar icons over the photo hero, restored on leave.
    DisposableEffect(view) {
        var ctx = view.context
        var activity: Activity? = null
        while (ctx is android.content.ContextWrapper) {
            if (ctx is Activity) { activity = ctx; break }
            ctx = ctx.baseContext
        }
        val window = activity?.window
        val controller = window?.let { WindowCompat.getInsetsController(it, view) }
        val prev = controller?.isAppearanceLightStatusBars ?: true
        controller?.isAppearanceLightStatusBars = false
        onDispose { controller?.isAppearanceLightStatusBars = prev }
    }

    val nearEnd by remember {
        derivedStateOf { (list.layoutInfo.visibleItemsInfo.lastOrNull()?.index ?: 0) >= list.layoutInfo.totalItemsCount - 4 }
    }
    LaunchedEffect(nearEnd, state.activeTab, state.videos.size, state.shorts.size, state.playlists.size) {
        if (!nearEnd) return@LaunchedEffect
        when (state.activeTab) {
            ChannelTab.Videos -> if (state.videos.isNotEmpty()) state.loadMore()
            ChannelTab.Shorts -> if (state.shorts.isNotEmpty()) state.loadMoreShorts()
            ChannelTab.Playlists -> if (state.hasMorePlaylists) state.loadMorePlaylists()
            else -> {}
        }
    }

    // Guard: if Home has no sections, never sit on it.
    LaunchedEffect(state.home, state.details) {
        val tabs = state.visibleTabs()
        if (state.activeTab !in tabs) state.selectTab(tabs.firstOrNull() ?: ChannelTab.Videos)
    }

    // 200ms cross-fade between tab contents.
    val contentFade = remember { Animatable(1f) }
    LaunchedEffect(state.activeTab) {
        if (reduced) { contentFade.snapTo(1f) } else {
            contentFade.snapTo(0f)
            contentFade.animateTo(1f, tween(200, easing = FastOutSlowInEasing))
        }
    }
    val widePad = with(androidx.compose.ui.platform.LocalConfiguration.current) {
        if (screenWidthDp > 992) ((screenWidthDp - 960) / 2).dp else 0.dp
    }
    val contentMod = Modifier
        .padding(horizontal = widePad)
        .graphicsLayer { alpha = contentFade.value }

    Box(Modifier.fillMaxSize().background(c.surface)) {
    CollapsingHeaderLayout(
        header = {
        BackScreenHeader(onBack = onBack) {
            ChannelNameWithBadge(
                state.details?.name.orEmpty(),
                verified = state.details?.verified == true,
                modifier = Modifier.weight(1f),
                fontSize = 22.sp,
                maxLines = 1,
                letterSpacing = (-0.6).sp,
            )
        }
        },
    ) { top ->
        val d = state.details
        when {
            d == null && state.error != null -> Box(Modifier.padding(top = top)) { EmptyState(
                Icons.Rounded.CloudOff, "Couldn't load this channel", state.error.orEmpty(),
                action = { PillButton("Try again", state::load) },
            ) }
            d == null -> Box(Modifier.fillMaxWidth().padding(top = top + 60.dp), Alignment.Center) {
                CircularProgressIndicator(color = c.primary, strokeWidth = 4.dp, modifier = Modifier.size(36.dp))
            }
            else -> {
                val statusTop = WindowInsets.statusBars.asPaddingValues().calculateTopPadding()
                val latestEntries = remember(state.videos, state.shorts, state.home) { buildLatestEntries(state) }

                // Hero scroll progress: 0 = full hero, 1 = fully collapsed.
                val heroProgress by remember {
                    derivedStateOf {
                        if (list.firstVisibleItemIndex > 0) 1f
                        else (list.firstVisibleItemScrollOffset.toFloat() / 900f).coerceIn(0f, 1f)
                    }
                }

                Box(Modifier.fillMaxSize()) {
                LazyColumn(state = list, contentPadding = contentPadding.withTop(top)) {
                    item(key = "hero") {
                        ChannelHero(
                            d = d,
                            statusTop = statusTop,
                            scrollOffsetPx = { if (list.firstVisibleItemIndex == 0) list.firstVisibleItemScrollOffset else 1200 },
                            collapse = heroProgress,
                        )
                    }
                    item(key = "subbar") {
                        ChannelSubscribeBar(
                            channelId = d.id,
                            subscribed = state.subscribed ?: false,
                            onSubscribe = { state.toggleSubscribe(onMessage, onSignIn) },
                            modifier = Modifier.then(contentMod),
                        )
                    }
                    item(key = "tabs") {
                        ChannelTabStrip(
                            tabs = state.visibleTabs(),
                            selected = state.activeTab,
                            onSelect = { state.selectTab(it) },
                        )
                    }
                    when (state.activeTab) {
                        ChannelTab.Home -> {
                            val latest = latestEntries
                            if (latest.isNotEmpty()) {
                                item(key = "latest_title") { MixSectionTitle(I18n.t("latest", "Latest")) }
                                item(key = "latest") {
                                    val latestVisible by remember {
                                        derivedStateOf { list.layoutInfo.visibleItemsInfo.any { it.key == "latest" } }
                                    }
                                    LatestAutoGrid(
                                        entries = latest,
                                        onOpen = onOpen,
                                        onOpenShort = onOpenShort,
                                        onOpenPlaylist = onOpenPlaylist,
                                        isPlaying = playerHasVideo,
                                        visible = latestVisible,
                                        modifier = Modifier.then(contentMod),
                                    )
                                }
                            }
                            state.home?.shelves
                                ?.filter { it.playlistId != null && (it.videos.isNotEmpty() || it.playlists.isNotEmpty()) }
                                ?.take(2)
                                ?.takeIf { it.isNotEmpty() }
                                ?.let { series ->
                                    item(key = "featured_title") { MixSectionTitle(I18n.t("featured_series", "Featured series")) }
                                    item(key = "featured_row") {
                                        val rowState = rememberLazyListState()
                                        LazyRow(
                                            state = rowState,
                                            flingBehavior = rememberSnapFlingBehavior(rowState),
                                            contentPadding = PaddingValues(horizontal = 16.dp),
                                            horizontalArrangement = Arrangement.spacedBy(8.dp),
                                            modifier = Modifier.then(contentMod),
                                        ) {
                                            items(series, key = { "series_" + (it.playlistId ?: it.title) }) { shelf ->
                                                SeriesCard(shelf, onOpenPlaylist)
                                            }
                                        }
                                    }
                                }
                            val plRow = state.home?.homePlaylists?.ifEmpty { state.playlists }.orEmpty().take(10)
                            if (plRow.isNotEmpty()) {
                                item(key = "playlists_row_title") { MixSectionTitle(I18n.t("playlists", "Playlists")) }
                                item(key = "playlists_row") {
                                    PlaylistsRow(plRow, onOpenPlaylist, Modifier.then(contentMod))
                                }
                            }
                            state.home?.shelves
                                ?.firstOrNull { s -> s.title.contains("podcast", ignoreCase = true) || s.title.contains("पॉडकास्ट") }
                                ?.takeIf { it.videos.isNotEmpty() }
                                ?.let { pod ->
                                    item(key = "podcast_title") { MixSectionTitle(I18n.t("podcast", "Podcast")) }
                                    item(key = "podcast") {
                                        PodcastCard(pod, onListen, Modifier.padding(horizontal = 16.dp, vertical = 6.dp).then(contentMod))
                                    }
                                }
                            state.home?.suggested?.takeIf { it.isNotEmpty() }?.let { sug ->
                                item(key = "suggest_title") { MixSectionTitle(I18n.t("channels_you_may_like", "Channels you may like")) }
                                item(key = "suggest") {
                                    SuggestedRow(sug, onMessage, Modifier.then(contentMod))
                                }
                            }
                        }
                        ChannelTab.Videos -> {
                            item(key = "sort_chips") {
                                ChannelSortChips(state.sort, onSelect = { state.selectSort(it) }, modifier = Modifier.then(contentMod))
                            }
                            items(state.videos, key = { it.id }) { video ->
                                MixVideoRow(video, onClick = { onOpen(video) }, modifier = Modifier.animateItem().then(contentMod))
                            }
                            if (state.loading || state.hasMore || state.sortPaging) item {
                                Box(Modifier.fillMaxWidth().padding(28.dp), Alignment.Center) {
                                    CircularProgressIndicator(color = c.primary, strokeWidth = 4.dp, modifier = Modifier.size(32.dp))
                                }
                            }
                        }
                        ChannelTab.Shorts -> {
                            if (state.shortsLoading && state.shorts.isEmpty()) {
                                item {
                                    Box(Modifier.fillMaxWidth().padding(48.dp), Alignment.Center) {
                                        CircularProgressIndicator(color = c.primary, strokeWidth = 4.dp, modifier = Modifier.size(32.dp))
                                    }
                                }
                            } else if (state.shorts.isEmpty()) {
                                item {
                                    EmptyState(
                                        Icons.Rounded.CloudOff,
                                        "No Shorts yet",
                                        "This channel hasn't posted any Shorts.",
                                    )
                                }
                            } else {
                                items(state.shorts.chunked(3), key = { row -> row.first().id }) { row ->
                                    ShortsRow(row, onOpenShort, Modifier.animateItem().then(contentMod))
                                }
                                if (state.shortsLoading) item {
                                    Box(Modifier.fillMaxWidth().padding(28.dp), Alignment.Center) {
                                        CircularProgressIndicator(color = c.primary, strokeWidth = 4.dp, modifier = Modifier.size(32.dp))
                                    }
                                }
                            }
                        }
                        ChannelTab.Live -> {
                            if (state.liveLoading) {
                                item {
                                    Box(Modifier.fillMaxWidth().padding(48.dp), Alignment.Center) {
                                        CircularProgressIndicator(color = c.primary, strokeWidth = 4.dp, modifier = Modifier.size(32.dp))
                                    }
                                }
                            } else if (state.liveVideos.isEmpty()) {
                                item {
                                    EmptyState(
                                        Icons.Rounded.CloudOff,
                                        "No live streams",
                                        "This channel has no active live streams or past live broadcasts.",
                                    )
                                }
                            } else {
                                items(state.liveVideos, key = { it.id }) { video ->
                                    MixVideoRow(video, onClick = { onOpen(video) }, modifier = Modifier.animateItem().then(contentMod))
                                }
                            }
                        }
                        ChannelTab.Playlists -> {
                            if (state.playlistsLoading && state.playlists.isEmpty()) {
                                item {
                                    Box(Modifier.fillMaxWidth().padding(48.dp), Alignment.Center) {
                                        CircularProgressIndicator(color = c.primary, strokeWidth = 4.dp, modifier = Modifier.size(32.dp))
                                    }
                                }
                            } else if (state.playlists.isEmpty()) {
                                item {
                                    EmptyState(
                                        Icons.Rounded.CloudOff,
                                        "No playlists",
                                        "This channel hasn't created any playlists.",
                                    )
                                }
                            } else {
                                items(state.playlists.chunked(2), key = { row -> row.first().id }) { row ->
                                    Row(
                                        Modifier
                                            .fillMaxWidth()
                                            .padding(horizontal = 16.dp, vertical = 6.dp)
                                            .then(contentMod),
                                        horizontalArrangement = Arrangement.spacedBy(8.dp),
                                    ) {
                                        row.forEach { pl ->
                                            PlaylistCard(pl, onOpenPlaylist, Modifier.weight(1f))
                                        }
                                        repeat(2 - row.size) { Spacer(Modifier.weight(1f)) }
                                    }
                                }
                                if (state.hasMorePlaylists) item {
                                    Box(Modifier.fillMaxWidth().padding(28.dp), Alignment.Center) {
                                        CircularProgressIndicator(color = c.primary, strokeWidth = 4.dp, modifier = Modifier.size(32.dp))
                                    }
                                }
                            }
                        }
                        ChannelTab.Community -> {
                            if (state.communityLoading) {
                                item {
                                    Box(Modifier.fillMaxWidth().padding(48.dp), Alignment.Center) {
                                        CircularProgressIndicator(color = c.primary, strokeWidth = 4.dp, modifier = Modifier.size(32.dp))
                                    }
                                }
                            } else if (state.communityPosts.isEmpty()) {
                                item {
                                    EmptyState(
                                        Icons.Rounded.CloudOff,
                                        "No community posts",
                                        "This channel hasn't posted anything to their community tab yet.",
                                    )
                                }
                            } else {
                                items(state.communityPosts, key = { it.id }) { post -> CommunityCard(post) }
                            }
                        }
                    }
                }

                // Compact pinned bar, fading in as the hero collapses.
                val compactAlpha by animateFloatAsState(
                    targetValue = heroProgress,
                    animationSpec = tween(180, easing = FastOutSlowInEasing),
                    label = "compactAlpha",
                )
                if (compactAlpha > 0.01f) {
                    Row(
                        Modifier
                            .align(Alignment.TopCenter)
                            .statusBarsPadding()
                            .padding(horizontal = 58.dp, vertical = 8.dp)
                            .graphicsLayer { alpha = compactAlpha },
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        ChannelAvatar(d.avatar, d.name, size = 34)
                        Spacer(Modifier.width(10.dp))
                        ChannelNameWithBadge(
                            d.name,
                            verified = d.verified,
                            modifier = Modifier.weight(1f),
                            fontSize = 17.sp,
                            maxLines = 1,
                        )
                        Spacer(Modifier.width(10.dp))
                        CompactSubscribePill(state.subscribed ?: false) { state.toggleSubscribe(onMessage, onSignIn) }
                    }
                }
                }
            }
        }
    }
    }
}

@Composable
private fun SectionTitle(text: String) {
    Text(
        text,
        color = MaterialTheme.colorScheme.onSurface,
        fontSize = 15.5.sp,
        fontWeight = FontWeight.Bold,
        modifier = Modifier.padding(start = 16.dp, end = 16.dp, top = 14.dp, bottom = 8.dp),
    )
}

@Composable
private fun ChannelHero(
    d: ChannelDetails,
    statusTop: androidx.compose.ui.unit.Dp,
    scrollOffsetPx: () -> Int,
    collapse: Float,
) {
    val density = LocalDensity.current
    val c = MaterialTheme.colorScheme
    var bannerFailed by remember(d.banner) { mutableStateOf(false) }
    val banner = d.banner

    Box(Modifier.fillMaxWidth().height(260.dp + statusTop)) {
        when {
            banner != null && !bannerFailed -> {
                AsyncImage(
                    model = banner,
                    contentDescription = null,
                    contentScale = androidx.compose.ui.layout.ContentScale.Crop,
                    onState = { if (it is AsyncImagePainter.State.Error) bannerFailed = true },
                    modifier = Modifier
                        .fillMaxSize()
                        .graphicsLayer {
                            val off = with(density) { scrollOffsetPx().toDp().toPx() }
                            translationY = off * 0.5f
                            alpha = 1f - collapse * 0.35f
                        },
                )
            }
            d.avatar != null -> {
                // No banner (or it failed): blurred, darkened avatar hero. Never empty.
                Box(
                    Modifier
                        .fillMaxSize()
                        .background(MaterialTheme.colorScheme.surfaceVariant)
                        .graphicsLayer { alpha = 1f - collapse * 0.35f },
                ) {
                    AsyncImage(
                        model = d.avatar,
                        contentDescription = null,
                        contentScale = androidx.compose.ui.layout.ContentScale.Crop,
                        modifier = Modifier
                            .fillMaxSize()
                            .graphicsLayer { scaleX = 2.2f; scaleY = 2.2f }
                            .blur(28.dp),
                    )
                }
            }
            else -> {
                Box(Modifier.fillMaxSize().background(MaterialTheme.colorScheme.surfaceVariant))
            }
        }
        // Readability scrims.
        Box(
            Modifier
                .matchParentSize()
                .background(
                    Brush.verticalGradient(
                        0f to Color.Black.copy(alpha = 0.38f),
                        0.24f to Color.Transparent,
                        0.42f to Color.Transparent,
                        0.78f to Color.Black.copy(alpha = 0.42f),
                        1f to (if (isDarkTheme()) c.background else Color.Black.copy(alpha = 0.74f)),
                    ),
                ),
        )
        Column(Modifier.align(Alignment.BottomStart).fillMaxWidth().padding(start = 16.dp, end = 16.dp, bottom = 14.dp)) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Box(Modifier.size(66.dp)) {
                    ChannelAvatar(d.avatar, d.name, size = 62)
                    Box(Modifier.fillMaxSize().border(2.dp, Color.White, CircleShape))
                }
                Spacer(Modifier.width(14.dp))
                Column(Modifier.weight(1f)) {
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Text(
                            d.name,
                            color = Color.White,
                            fontFamily = RoundedHeavy,
                            fontWeight = FontWeight.ExtraBold,
                            fontSize = 20.sp,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                            modifier = Modifier.weight(1f, fill = false),
                        )
                        if (d.verified) {
                            Spacer(Modifier.width(5.dp))
                            Icon(Icons.Rounded.Verified, "Verified", Modifier.size(17.dp), tint = Color.White)
                        }
                    }
                    val stats = channelStatLine(d.subscribers, d.videoCount)
                    Spacer(Modifier.height(3.dp))
                    Text(
                        listOfNotNull(d.handle?.let { "@$it" }, stats.takeIf { it.isNotBlank() }).joinToString("  ·  "),
                        color = Color.White.copy(alpha = 0.8f),
                        fontSize = 13.5.sp,
                        fontWeight = FontWeight.Medium,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                    )
                }
            }
            if (d.description.isNotBlank()) {
                Spacer(Modifier.height(8.dp))
                Text(
                    d.description,
                    color = Color.White.copy(alpha = 0.72f),
                    fontSize = 13.sp,
                    lineHeight = 18.sp,
                    maxLines = 2,
                    overflow = TextOverflow.Ellipsis,
                )
            }
        }
    }
}

/** Bell preference per channel, stored locally (no server notification API). */
/** Full-width red Subscribe bar + bell button (Mix). */
@Composable
private fun ChannelSubscribeBar(
    channelId: String,
    subscribed: Boolean,
    onSubscribe: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val c = MaterialTheme.colorScheme
    Row(
        modifier
            .fillMaxWidth()
            .padding(horizontal = 16.dp, vertical = 8.dp),
        horizontalArrangement = Arrangement.spacedBy(8.dp),
    ) {
        Box(
            Modifier
                .weight(1f)
                .height(40.dp)
                .clip(RoundedCornerShape(11.dp))
                .background(if (subscribed) c.secondaryContainer else Mix.Accent)
                .pressable(onClick = onSubscribe),
            contentAlignment = Alignment.Center,
        ) {
            Text(
                if (subscribed) I18n.t("subscribed", "Subscribed") else I18n.t("subscribe", "Subscribe"),
                color = if (subscribed) c.onSecondaryContainer else Color.White,
                fontWeight = FontWeight.Bold,
                fontSize = 13.5.sp,
            )
        }
        // The bell beside Subscribe: hidden until subscribed, as on YouTube.
        // Tapping it opens the level picker; the icon shows the chosen level
        // and the background check honours it.
        if (subscribed) {
            var picker by remember(channelId) { mutableStateOf(false) }
            var level by remember(channelId) { mutableStateOf(Notifs.level(channelId)) }
            Box {
                Box(
                    Modifier
                        .size(40.dp)
                        .clip(RoundedCornerShape(11.dp))
                        .background(c.secondaryContainer)
                        .pressable { picker = true },
                    contentAlignment = Alignment.Center,
                ) {
                    Icon(
                        when (level) {
                            Notifs.ALL -> Icons.Rounded.Notifications
                            Notifs.PERSONALISED -> Icons.Rounded.NotificationsActive
                            Notifs.SILENT -> Icons.Rounded.NotificationsOff
                            else -> Icons.Rounded.NotificationsPaused
                        },
                        contentDescription = "Notification level",
                        tint = c.onSecondaryContainer,
                        modifier = Modifier.size(20.dp),
                    )
                }
                DropdownMenu(expanded = picker, onDismissRequest = { picker = false }) {
                    listOf(
                        "All" to Notifs.ALL,
                        "Personalised" to Notifs.PERSONALISED,
                        "Silent" to Notifs.SILENT,
                        "None" to Notifs.NONE,
                    ).forEach { (label, value) ->
                        DropdownMenuItem(
                            text = { Text(if (level == value) "\u2713 $label" else label) },
                            onClick = {
                                level = value
                                Notifs.setLevel(channelId, value)
                                picker = false
                            },
                        )
                    }
                }
            }
        }
    }
}

@Composable
private fun CompactSubscribePill(subscribed: Boolean, onClick: () -> Unit) {
    val c = MaterialTheme.colorScheme
    val container by animateColorAsState(
        targetValue = if (subscribed) c.secondaryContainer else c.primary,
        animationSpec = tween(240, easing = Motion.Emphasized),
        label = "compactSubContainer",
    )
    val content by animateColorAsState(
        targetValue = if (subscribed) c.onSecondaryContainer else c.onPrimary,
        animationSpec = tween(240, easing = Motion.Emphasized),
        label = "compactSubContent",
    )
    Box(
        Modifier
            .clip(RoundedCornerShape(50))
            .background(container)
            .pressable(onClick = onClick)
            .padding(horizontal = 14.dp, vertical = 7.dp),
    ) {
        Text(
            if (subscribed) I18n.t("subscribed", "Subscribed") else I18n.t("subscribe", "Subscribe"),
            color = content,
            fontWeight = FontWeight.Bold,
            fontSize = 13.sp,
        )
    }
}

/** Light tab row: 15sp medium labels, active marked by a 6dp dot that slides between tabs. */
@Composable
fun ChannelTabStrip(tabs: List<ChannelTab>, selected: ChannelTab, onSelect: (ChannelTab) -> Unit, modifier: Modifier = Modifier) {
    val accent = MaterialTheme.colorScheme.primary
    val reduced = rememberReducedMotion()
    val centers = remember { mutableStateMapOf<ChannelTab, Float>() }
    var boxWidthPx by remember { mutableStateOf(0f) }
    val dotPx = with(LocalDensity.current) { 6.dp.toPx() }
    val dotTarget = centers[selected] ?: (boxWidthPx / 2f)
    val dotX by animateFloatAsState(
        targetValue = dotTarget,
        animationSpec = if (reduced) tween(0) else tween(250, easing = FastOutSlowInEasing),
        label = "channelDot",
    )
    Box(
        modifier
            .fillMaxWidth()
            .onGloballyPositioned { boxWidthPx = it.size.width.toFloat() },
    ) {
        Row(
            Modifier
                .fillMaxWidth()
                .horizontalScroll(rememberScrollState())
                .padding(horizontal = 16.dp),
            horizontalArrangement = Arrangement.spacedBy(22.dp),
        ) {
            tabs.forEach { tab ->
                val active = tab == selected
                Text(
                    tab.label,
                    color = if (active) MaterialTheme.colorScheme.onSurface else MaterialTheme.colorScheme.onSurface.copy(alpha = 0.6f),
                    fontSize = 15.sp,
                    fontWeight = FontWeight.Medium,
                    maxLines = 1,
                    softWrap = false,
                    modifier = Modifier
                        .padding(vertical = 7.dp)
                        .onGloballyPositioned { coords ->
                            centers[tab] = coords.positionInParent().x + coords.size.width / 2f
                        }
                        .pressable(pressedScale = 0.96f) { onSelect(tab) },
                )
            }
        }
        Box(
            Modifier
                .align(Alignment.BottomCenter)
                .padding(bottom = 1.dp)
                .graphicsLayer { translationX = dotX - boxWidthPx / 2f }
                .size(6.dp)
                .background(accent, CircleShape),
        )
    }
}

private fun Modifier.offsetPx(x: Float): Modifier = this.then(
    Modifier.graphicsLayer { translationX = x }
)

// ---- Channel Home sections (v0.0.6) ----

private const val LATEST_ROW_MS = 6000L

@Composable
private fun LatestAutoGrid(
    entries: List<LatestEntry>,
    onOpen: (VideoItem) -> Unit,
    onOpenShort: (VideoItem) -> Unit,
    onOpenPlaylist: (PlaylistRef) -> Unit,
    isPlaying: Boolean,
    visible: Boolean,
    modifier: Modifier = Modifier,
) {
    val reduced = rememberReducedMotion()
    val autoScrollOn = ChannelHomeSettings.autoScrollLatest && !reduced
    val grid = rememberLazyGridState()
    var lastTouchAt by remember { mutableLongStateOf(0L) }

    BoxWithConstraints(modifier.fillMaxWidth().padding(horizontal = 16.dp)) {
        val gap = 8.dp
        val colW = (maxWidth - gap * 2) / 3
        val tileText = 44.dp
        val rowH = colW * 9f / 16f + tileText
        val rows = (entries.size + 2) / 3
        val visibleRows = if (rows >= 2) 2 else 1
        val containerH = rowH * visibleRows + gap * (visibleRows - 1)

        val idle = SystemClock.elapsedRealtime() - lastTouchAt >= 4000L
        val paused = !autoScrollOn || isPlaying || !visible || !idle

        val rowHPx = with(LocalDensity.current) { rowH.toPx() }
        val speedPxPerMs = rowHPx / LATEST_ROW_MS

        LaunchedEffect(paused, rows) {
            if (paused) return@LaunchedEffect
            var prev = -1L
            while (true) {
                var reset = false
                withFrameMillis { now ->
                    if (prev > 0) {
                        val dt = (now - prev).coerceIn(0L, 100L)
                        grid.dispatchRawDelta(speedPxPerMs * dt)
                        if (!grid.canScrollForward) reset = true
                    }
                    prev = now
                }
                if (reset) grid.scrollToItem(0)
            }
        }

        LazyVerticalGrid(
            columns = GridCells.Fixed(3),
            state = grid,
            userScrollEnabled = true,
            modifier = Modifier
                .fillMaxWidth()
                .height(containerH)
                .pointerInputTouchPause { lastTouchAt = SystemClock.elapsedRealtime() },
            horizontalArrangement = Arrangement.spacedBy(gap),
            verticalArrangement = Arrangement.spacedBy(gap),
        ) {
            items(entries.size) { i ->
                val e = entries[i]
                Box(Modifier.fillMaxWidth()) {
                    when (e) {
                        is LatestEntry.Vid -> LatestVideoTile(e.v, e.short, onOpen, onOpenShort)
                        is LatestEntry.Pl -> LatestPlaylistTile(e.p, onOpenPlaylist)
                    }
                }
            }
        }
    }
}

/** Marks every touch on the Latest grid so its auto-scroll can pause instantly. */
private fun Modifier.pointerInputTouchPause(onTouch: () -> Unit): Modifier =
    this.then(
        Modifier.pointerInput(Unit) {
            awaitEachGesture {
                awaitFirstDown(requireUnconsumed = false)
                onTouch()
                do {
                    val event = awaitPointerEvent()
                } while (event.changes.any { it.pressed })
                onTouch()
            }
        },
    )

@Composable
private fun LatestVideoTile(v: VideoItem, short: Boolean, onOpen: (VideoItem) -> Unit, onOpenShort: (VideoItem) -> Unit) {
    val c = MaterialTheme.colorScheme
    Column(
        Modifier
            .fillMaxWidth()
            .pressable(pressedScale = 0.97f) { if (short) onOpenShort(v) else onOpen(v) },
    ) {
        Box(
            Modifier
                .fillMaxWidth()
                .aspectRatio(16f / 9f)
                .clip(RoundedCornerShape(14.dp)),
        ) {
            Thumbnail(v.thumbnail, Modifier.fillMaxSize(), radius = 0, videoId = v.id)
            if (short) {
                Box(
                    Modifier
                        .align(Alignment.TopStart)
                        .padding(6.dp)
                        .clip(RoundedCornerShape(6.dp))
                        .background(Color.Black.copy(alpha = 0.65f))
                        .padding(horizontal = 5.dp, vertical = 2.dp),
                ) {
                    Text("Shorts", color = Color.White, fontSize = 9.sp, fontWeight = FontWeight.Bold)
                }
            }
        }
        Spacer(Modifier.height(6.dp))
        Text(
            v.title,
            color = c.onSurface,
            fontSize = 13.sp,
            lineHeight = 17.sp,
            fontWeight = FontWeight.SemiBold,
            maxLines = 2,
            overflow = TextOverflow.Ellipsis,
        )
        Spacer(Modifier.height(2.dp))
        val meta = listOfNotNull(
            v.views.takeIf { it > 0 }?.let { "${formatCount(it)} ${I18n.t("views", "views")}" },
            v.uploaded?.takeIf { it.isNotBlank() },
        ).joinToString(" · ")
        if (meta.isNotBlank()) {
            Text(meta, color = c.onSurfaceVariant, fontSize = 11.sp, maxLines = 1, overflow = TextOverflow.Ellipsis)
        }
    }
}

private fun playlistSubtitle(p: ChannelPlaylistCard): String =
    if (p.count > 0) "${p.count} ${I18n.t("videos", "videos")}" else I18n.t("playlist", "Playlist")

@Composable
private fun LatestPlaylistTile(p: ChannelPlaylistCard, onOpenPlaylist: (PlaylistRef) -> Unit) {
    val c = MaterialTheme.colorScheme
    Column(
        Modifier
            .fillMaxWidth()
            .pressable(pressedScale = 0.97f) { onOpenPlaylist(PlaylistRef(p.id, p.title, p.thumbnail, playlistSubtitle(p))) },
    ) {
        Box(
            Modifier
                .fillMaxWidth()
                .aspectRatio(16f / 9f)
                .clip(RoundedCornerShape(14.dp)),
        ) {
            Thumbnail(p.thumbnail, Modifier.fillMaxSize(), radius = 0)
            Box(
                Modifier
                    .align(Alignment.BottomEnd)
                    .padding(6.dp)
                    .clip(RoundedCornerShape(6.dp))
                    .background(Color.Black.copy(alpha = 0.7f))
                    .padding(horizontal = 6.dp, vertical = 2.dp),
            ) {
                Text(
                    playlistSubtitle(p),
                    color = Color.White,
                    fontSize = 9.sp,
                    fontWeight = FontWeight.Bold,
                    maxLines = 1,
                )
            }
        }
        Spacer(Modifier.height(6.dp))
        Text(
            p.title,
            color = c.onSurface,
            fontSize = 13.sp,
            lineHeight = 17.sp,
            fontWeight = FontWeight.SemiBold,
            maxLines = 2,
            overflow = TextOverflow.Ellipsis,
        )
        Text(I18n.t("playlist", "Playlist"), color = c.onSurfaceVariant, fontSize = 11.sp, maxLines = 1, overflow = TextOverflow.Ellipsis)
    }
}

@Composable
private fun SeriesCard(shelf: ChannelHomeShelf, onOpenPlaylist: (PlaylistRef) -> Unit, modifier: Modifier = Modifier) {
    val thumb = shelf.videos.firstOrNull()?.thumbnail ?: shelf.playlists.firstOrNull()?.thumbnail
    val plId = shelf.playlistId ?: shelf.playlists.firstOrNull()?.id ?: return
    val count = shelf.playlists.firstOrNull()?.count?.takeIf { it > 0 } ?: shelf.videos.size
    val updated = shelf.videos.firstOrNull()?.uploaded
    Box(
        modifier
            .fillMaxWidth()
            .aspectRatio(16f / 9f)
            .clip(RoundedCornerShape(14.dp))
            .pressable(pressedScale = 0.98f) {
                onOpenPlaylist(PlaylistRef(plId, shelf.title, thumb, "$count ${I18n.t("videos", "videos")}"))
            },
    ) {
        Thumbnail(thumb, Modifier.fillMaxSize(), radius = 0)
        Box(
            Modifier
                .matchParentSize()
                .background(Brush.verticalGradient(0.45f to Color.Transparent, 1f to Color.Black.copy(alpha = 0.75f))),
        )
        Column(Modifier.align(Alignment.BottomStart).padding(12.dp)) {
            Text(
                shelf.title.ifBlank { I18n.t("featured_series", "Featured series") },
                color = Color.White,
                fontSize = 15.sp,
                fontWeight = FontWeight.Bold,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
            Spacer(Modifier.height(2.dp))
            Text(
                listOfNotNull("$count ${I18n.t("videos", "videos")}", updated).joinToString(" · "),
                color = Color.White.copy(alpha = 0.8f),
                fontSize = 12.sp,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
        }
    }
}

@Composable
private fun PlaylistsRow(cards: List<ChannelPlaylistCard>, onOpenPlaylist: (PlaylistRef) -> Unit, modifier: Modifier = Modifier) {
    val state = rememberLazyListState()
    LazyRow(
        state = state,
        flingBehavior = rememberSnapFlingBehavior(state),
        contentPadding = PaddingValues(horizontal = 16.dp),
        horizontalArrangement = Arrangement.spacedBy(8.dp),
        modifier = modifier.fillMaxWidth(),
    ) {
        items(cards.size) { i ->
            PlaylistCard(cards[i], onOpenPlaylist, Modifier.width(150.dp))
        }
    }
}

@Composable
private fun PlaylistCard(p: ChannelPlaylistCard, onOpenPlaylist: (PlaylistRef) -> Unit, modifier: Modifier = Modifier) {
    val c = MaterialTheme.colorScheme
    Column(
        modifier
            .pressable(pressedScale = 0.97f) { onOpenPlaylist(PlaylistRef(p.id, p.title, p.thumbnail, playlistSubtitle(p))) },
    ) {
        Box(
            Modifier
                .fillMaxWidth()
                .aspectRatio(16f / 9f)
                .clip(RoundedCornerShape(14.dp)),
        ) {
            Thumbnail(p.thumbnail, Modifier.fillMaxSize(), radius = 0)
            if (p.count > 0) {
                Box(
                    Modifier
                        .align(Alignment.BottomEnd)
                        .padding(6.dp)
                        .clip(RoundedCornerShape(6.dp))
                        .background(Color.Black.copy(alpha = 0.7f))
                        .padding(horizontal = 6.dp, vertical = 2.dp),
                ) {
                    Text("${p.count}", color = Color.White, fontSize = 10.sp, fontWeight = FontWeight.Bold)
                }
            }
        }
        Spacer(Modifier.height(6.dp))
        Text(
            p.title,
            color = c.onSurface,
            fontSize = 13.sp,
            lineHeight = 17.sp,
            fontWeight = FontWeight.SemiBold,
            maxLines = 2,
            overflow = TextOverflow.Ellipsis,
        )
        Text(playlistSubtitle(p), color = c.onSurfaceVariant, fontSize = 11.sp, maxLines = 1, overflow = TextOverflow.Ellipsis)
    }
}

@Composable
private fun PodcastCard(shelf: ChannelHomeShelf, onListen: (VideoItem) -> Unit, modifier: Modifier = Modifier) {
    val c = MaterialTheme.colorScheme
    val latest = shelf.videos.firstOrNull() ?: return
    Row(
        modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(14.dp))
            .background(c.surfaceContainerHigh)
            .padding(12.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Box(Modifier.size(84.dp).clip(RoundedCornerShape(12.dp))) {
            Thumbnail(latest.thumbnail, Modifier.fillMaxSize(), radius = 0, videoId = latest.id)
        }
        Spacer(Modifier.width(12.dp))
        Column(Modifier.weight(1f)) {
            Text(
                shelf.title.ifBlank { I18n.t("podcast", "Podcast") },
                color = c.onSurface,
                fontSize = 15.sp,
                fontWeight = FontWeight.Bold,
                maxLines = 2,
                overflow = TextOverflow.Ellipsis,
            )
            Spacer(Modifier.height(3.dp))
            Text(
                listOfNotNull(
                    "${shelf.videos.size} ${I18n.t("episodes", "episodes")}",
                    latest.uploaded?.takeIf { it.isNotBlank() }?.let { "${I18n.t("updated", "updated")} $it" },
                ).joinToString(" · "),
                color = c.onSurfaceVariant,
                fontSize = 12.sp,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
            Spacer(Modifier.height(8.dp))
            Box(
                Modifier
                    .clip(RoundedCornerShape(50))
                    .background(c.primary)
                    .pressable(onClick = { onListen(latest) })
                    .padding(horizontal = 16.dp, vertical = 7.dp),
            ) {
                Text(
                    I18n.t("listen", "LISTEN"),
                    color = c.onPrimary,
                    fontWeight = FontWeight.ExtraBold,
                    fontSize = 12.sp,
                    letterSpacing = 1.sp,
                )
            }
        }
    }
}

@Composable
private fun SuggestedRow(cards: List<ChannelSuggestCard>, onMessage: (String) -> Unit, modifier: Modifier = Modifier) {
    val opener = LocalChannelOpener.current
    LazyRow(
        contentPadding = PaddingValues(horizontal = 16.dp),
        horizontalArrangement = Arrangement.spacedBy(8.dp),
        modifier = modifier.fillMaxWidth(),
    ) {
        items(cards.size) { i ->
            val ch = cards[i]
            Column(
                Modifier
                    .width(136.dp)
                    .clip(RoundedCornerShape(14.dp))
                    .background(MaterialTheme.colorScheme.surfaceContainerHigh)
                    .pressable { opener("https://www.youtube.com/channel/${ch.id}") }
                    .padding(10.dp),
                horizontalAlignment = Alignment.CenterHorizontally,
            ) {
                ChannelAvatar(ch.avatar, ch.name, size = 56)
                Spacer(Modifier.height(8.dp))
                Text(
                    ch.name,
                    fontSize = 13.sp,
                    fontWeight = FontWeight.SemiBold,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                    textAlign = TextAlign.Center,
                )
                if (ch.subscribers > 0) {
                    Spacer(Modifier.height(1.dp))
                    Text(
                        "${formatCount(ch.subscribers)} ${I18n.t("subscribers", "subscribers")}",
                        fontSize = 11.sp,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                }
                Spacer(Modifier.height(8.dp))
                if (Account.signedIn) InlineSubscribeButton(ch.id, onMessage)
            }
        }
    }
}

@Composable
private fun InlineSubscribeButton(channelId: String, onMessage: (String) -> Unit) {
    var st by remember(channelId) { mutableStateOf<Boolean?>(null) }
    val scope = rememberCoroutineScope()
    // ONE shared subscription state: reads and writes go through Subs, so
    // this pill agrees with the channel bar and the player pill at once.
    LaunchedEffect(channelId) {
        st = Subs.ensure(channelId)
    }
    val c = MaterialTheme.colorScheme
    val container by animateColorAsState(
        targetValue = if (st == true) c.secondaryContainer else c.primary,
        animationSpec = tween(240, easing = Motion.Emphasized),
        label = "inlineSubContainer",
    )
    val content by animateColorAsState(
        targetValue = if (st == true) c.onSecondaryContainer else c.onPrimary,
        animationSpec = tween(240, easing = Motion.Emphasized),
        label = "inlineSubContent",
    )
    Box(
        Modifier
            .clip(RoundedCornerShape(50))
            .background(container)
            .pressable {
                val before = st ?: return@pressable
                st = !before
                scope.launch {
                    val now = Subs.toggle(channelId)
                    if (now == null) { st = before; onMessage("Couldn't update your subscription.") }
                    else st = now
                }
            }
            .padding(horizontal = 12.dp, vertical = 6.dp),
    ) {
        Text(
            if (st == true) I18n.t("subscribed", "Subscribed") else I18n.t("subscribe", "Subscribe"),
            color = content,
            fontSize = 12.sp,
            fontWeight = FontWeight.Bold,
        )
    }
}

@Composable
private fun ShortsRow(row: List<VideoItem>, onOpen: (VideoItem) -> Unit, modifier: Modifier = Modifier) {
    Row(
        modifier
            .fillMaxWidth()
            .padding(horizontal = 16.dp, vertical = 6.dp),
        horizontalArrangement = Arrangement.spacedBy(8.dp),
    ) {
        row.forEach { video -> ShortTile(video, Modifier.weight(1f), onOpen) }
        repeat(3 - row.size) { Spacer(Modifier.weight(1f)) }
    }
}

@Composable
private fun ShortTile(video: VideoItem, modifier: Modifier, onOpen: (VideoItem) -> Unit) {
    Box(
        modifier
            .fillMaxWidth()
            .aspectRatio(9f / 16f)
            .clip(RoundedCornerShape(14.dp))
            .pressable(pressedScale = 0.95f) { onOpen(video) },
    ) {
        Thumbnail(video.thumbnail, Modifier.fillMaxSize(), radius = 0, videoId = video.id)
        Box(
            Modifier
                .fillMaxSize()
                .background(
                    Brush.verticalGradient(
                        0.5f to Color.Transparent,
                        1f to Color.Black.copy(alpha = 0.78f),
                    ),
                ),
        )
        Column(
            Modifier
                .align(Alignment.BottomStart)
                .padding(9.dp),
        ) {
            Text(
                video.title,
                color = Color.White,
                fontSize = 12.sp,
                lineHeight = 15.sp,
                fontWeight = FontWeight.Bold,
                maxLines = 2,
                overflow = TextOverflow.Ellipsis,
            )
            video.views.takeIf { it > 0 }?.let {
                Spacer(Modifier.height(3.dp))
                Text(
                    "${formatCount(it)} views",
                    color = Color.White.copy(alpha = 0.82f),
                    fontSize = 10.5.sp,
                    fontWeight = FontWeight.SemiBold,
                )
            }
        }
    }
}
