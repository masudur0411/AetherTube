package com.aethertube.app.bitchord

/*
 * Ported from BitChord (https://github.com/kushagrasinghx/BitChord), GPL-3.0.
 * Source: shared/src/commonMain/kotlin/com/music/bitchord/data/model/Models.kt
 * and TopPicks.kt. Adapted for AetherTube: kotlinx.serialization dropped
 * (AetherTube parses InnerTube JSON by hand), package moved.
 */

import kotlin.math.abs

/** Artwork for a list row: 52dp at most, about 160px on a 3x screen. */
const val ROW_ART_PX = 160

/** Artwork for a shelf card: 166dp wide, a little under 450px at 3x. */
const val CARD_ART_PX = 480

/** A card in a home-feed carousel: either a track (videoId) or an album/playlist (browseId). */
data class ShelfItem(
    val title: String,
    val subtitle: String,
    val thumbnailUrl: String?,
    val videoId: String?,
    val browseId: String?,
    /** A music-video upload rather than a catalogue track: widescreen art. */
    val isVideo: Boolean = false,
)

/** How a shelf's items are laid out: the web player's ShelfLayout, by the same rules. */
enum class ShelfLayout {
    /** Square cards in one scrolling row. */
    CARDS,

    /** Track rows, four to a column: Quick picks, Listen again, Recents. */
    LIST,

    /** Widescreen cards for music videos. */
    VIDEO,
}

data class HomeShelf(
    val title: String,
    val items: List<ShelfItem>,
    /** YouTube's "strapline", the grey line Apple Music runs under a heading. */
    val subtitle: String = "",
    val moreBrowseId: String? = null,
    val moreParams: String? = null,
    val layout: ShelfLayout = ShelfLayout.CARDS,
)

/** These shelves without their music videos, and without any shelf that leaves empty. */
fun List<HomeShelf>.withoutVideos(): List<HomeShelf> = mapNotNull { shelf ->
    if (shelf.layout == ShelfLayout.VIDEO) return@mapNotNull null
    val items = shelf.items.filterNot { it.isVideo }
    if (items.isEmpty()) null else shelf.copy(items = items)
}

/**
 * The layout a shelf of [items] gets, as the web player decides it: rows when
 * YouTube itself listed tracks as rows (or the shelf is Listen again, which
 * the web player shows that way), widescreen cards when most of it is videos.
 */
fun shelfLayoutFor(title: String, items: List<ShelfItem>, fromList: Boolean): ShelfLayout {
    if (items.isEmpty()) return ShelfLayout.CARDS
    val first = items.first()
    if (fromList && first.videoId != null) return ShelfLayout.LIST
    if (title.trim().equals("Listen again", ignoreCase = true)) return ShelfLayout.LIST
    if (items.count { it.isVideo } * 2 > items.size) return ShelfLayout.VIDEO
    return ShelfLayout.CARDS
}

/**
 * These shelves minus any that mostly repeat one already on the page, or one
 * earlier in this batch. YouTube serves the same new releases from two browse
 * endpoints under different headings, so a title check alone lets both through.
 *
 * Only browsable items (albums, playlists, artists) are compared. Song shelves
 * overlap on purpose: Recents and YouTube's own Listen again share tracks but
 * rank them differently.
 */
fun List<HomeShelf>.withoutRepeatsOf(existing: List<HomeShelf>): List<HomeShelf> {
    val shown = existing.toMutableList()
    return filter { shelf ->
        val keys = shelf.browseKeys()
        val repeat = keys.isNotEmpty() && shown.any { other ->
            val shared = other.browseKeys().count { it in keys }
            shared > 0 && shared >= REPEAT_SHELF_SHARE * minOf(shelf.items.size, other.items.size)
        }
        if (!repeat) shown += shelf
        !repeat
    }
}

/** Share of the smaller shelf's items both must hold for one to count as a repeat. */
private const val REPEAT_SHELF_SHARE = 0.6

private fun HomeShelf.browseKeys(): Set<String> = items.mapNotNullTo(HashSet()) { it.browseId }

/** The queue behind a station card: what a tap starts. */
data class WatchTarget(
    val playlistId: String,
    val videoId: String? = null,
    val params: String? = null,
)

/**
 * The cards of Home's Top Picks for You row, in the order they are laid out.
 * Each kind has its own artwork treatment and its own line above the title.
 */
enum class TopPickKind {
    /** The newest single or album from one of the listener's top artists. */
    LATEST_RELEASE,

    /** The account's own station: YouTube's My Supermix. */
    PERSONAL_STATION,

    /** A mood station, chosen for the time of day. */
    MOOD,

    /** An artist's Mix: the artist and the people their fans also play. */
    ARTIST_AND_SIMILAR,

    /** A discovery station: music like what the listener plays, none of it heard. */
    DISCOVERY,

    /** An artist the listener is thought to like. */
    ARTIST,
}

/**
 * Apple Music's Find Your Mood, matched to YouTube's mood categories. Each
 * mood keeps its YouTube browse id and, where several of Apple's moods share
 * one YouTube category, shelf words that steer it to the shelves that fit.
 */
enum class TopPickMood(val params: String, val shelfWords: List<String> = emptyList()) {
    ENERGY(ENERGIZE),
    RELAX(CHILL_CATEGORY, listOf("unwind", "peaceful", "relaxing", "laidback")),
    FEELING_BLUE(SAD, listOf("sad", "melanchol", "lonely")),
    FEEL_GOOD(FEEL_GOOD_CATEGORY),
    FOCUS(FOCUS_CATEGORY),
    HEARTBREAK(SAD, listOf("heartbreak", "breakup", "break-up", "broken", "heartache")),
    LOVE(ROMANCE),
    AFTER_HOURS(CHILL_CATEGORY, listOf("deep grooves", "electronic", "jazz", "r&b")),
    ALONE_TIME(CHILL_CATEGORY, listOf("mellow", "acoustic", "laidback")),
    CHILL(CHILL_CATEGORY, listOf("chill", "chilled")),
    COMMUTING(COMMUTE),
    EATING_COOKING(CHILL_CATEGORY, listOf("coffee", "soul", "jazz", "r&b")),
    EVENING(CHILL_CATEGORY, listOf("unwind", "acoustic", "laidback", "jazz")),
    FITNESS(WORKOUT, listOf("gym", "cardio", "essentials")),
    GAMING(GAMING_CATEGORY),
    HOME(CHILL_CATEGORY, listOf("coffee shop", "chill pop", "laidback")),
    MORNING(FEEL_GOOD_CATEGORY, listOf("happy", "confident", "pop")),
    MOTIVATION(ENERGIZE, listOf("motivation", "power", "beast")),
    OUTDOORS(WORKOUT, listOf("outdoor", "running")),
    PARTY(PARTY_CATEGORY),
    SLEEP(SLEEP_CATEGORY),
    SOCIAL(PARTY_CATEGORY, listOf("party today", "chill party", "throwback")),
    SPORTS(ENERGIZE, listOf("beast", "power", "hip-hop")),
    SUMMERTIME(FEEL_GOOD_CATEGORY, listOf("dance", "kicking back", "feel-good pop")),
    HOLIDAY(FEEL_GOOD_CATEGORY, listOf("throwback", "happy")),
    WEEKEND(PARTY_CATEGORY, listOf("party today", "dance")),
    WELLBEING(CHILL_CATEGORY, listOf("mindfulness", "meditation", "yoga")),
    WORK(FOCUS_CATEGORY, listOf("flow", "instrumental", "reading")),
    ;

    /** One of Apple's seven Find Your Mood stations, rather than an activity. */
    val isCoreMood: Boolean get() = ordinal <= LOVE.ordinal

    companion object {
        const val CATEGORY_BROWSE_ID = "FEmusic_moods_and_genres_category"
    }
}

// YouTube Music's mood categories, by id.
private const val CHILL_CATEGORY = "ggMPOg1uX1JOQWZFeDByc2Jm"
private const val COMMUTE = "ggMPOg1uX044Z2o5WERLckpU"
private const val ENERGIZE = "ggMPOg1uX2lRZUZiMnNrQnJW"
private const val FEEL_GOOD_CATEGORY = "ggMPOg1uXzZQbDB5eThLRTQ3"
private const val FOCUS_CATEGORY = "ggMPOg1uX0NvNGNhWThMYWRh"
private const val GAMING_CATEGORY = "ggMPOg1uX3NmUVV4Vzl3WGQ0"
private const val PARTY_CATEGORY = "ggMPOg1uX0pmQ0s2V0JRclZs"
private const val ROMANCE = "ggMPOg1uX0FzQ2FhZWtUY211"
private const val SAD = "ggMPOg1uX0JLQ0gySWZKZVY1"
private const val SLEEP_CATEGORY = "ggMPOg1uX1MxaFQ3Z0JMZkN4"
private const val WORKOUT = "ggMPOg1uX09LWkhnTjRGRUJh"

/**
 * One card of the Top Picks row. Holds only what the card shows and what a
 * tap needs. The queue behind a station is fetched when the card is tapped,
 * never ahead of time, so the row costs nothing beyond the requests that
 * built it.
 */
data class TopPick(
    val kind: TopPickKind,
    /** The release, artist or mix name. Empty where the card names itself. */
    val title: String = "",
    /** The line under the title: the release's artist, or a mix's artists. */
    val subtitle: String = "",
    /** The artist a card is billed under: Featuring, and Similar Artists. */
    val artistName: String? = null,
    /** The artist's YouTube channel, on the artist cards. */
    val artistBrowseId: String? = null,
    /** Pictures for the artwork; release cover or artist photo first. */
    val images: List<String> = emptyList(),
    /** The page a tap opens, for a card that is a release rather than a station. */
    val browseId: String? = null,
    /** The queue a tap starts, for a station. */
    val watch: WatchTarget? = null,
    val mood: TopPickMood? = null,
)
