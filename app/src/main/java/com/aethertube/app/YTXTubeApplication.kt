package com.aethertube.app

import android.app.Application
import android.content.Context
import com.aethertube.app.lyrics.LyricsPrefs
import coil.ImageLoader
import coil.ImageLoaderFactory
import coil.memory.MemoryCache
import com.aethertube.app.potoken.PoTokenGenerator
import org.schabi.newpipe.extractor.NewPipe
import org.schabi.newpipe.extractor.services.youtube.extractors.YoutubeStreamExtractor

class AetherTubeApplication : Application(), ImageLoaderFactory {

    companion object {
        lateinit var appContext: Context
            private set
    }

    override fun onCreate() {
        super.onCreate()
        CrashReport.install(this)
        appContext = applicationContext
        TvMode.init(this)
        LanguageSettings.init(this)
        GlassQuality.init(this)
        GlassSettings.init(this)
        NetworkSpeed.init(this)
        PlaybackBandwidth.init(this)
        NewPipe.init(NewPipeDownloader.instance)
        // The v0.0.12 launch crash showed nothing on the startup path may be
        // able to throw: a failure here degrades, it never kills the launch.
        runCatching { Notifs.init(this) }


        val poTokenGenerator = PoTokenGenerator()
        poTokenGenerator.initialize()
        YoutubeStreamExtractor.setPoTokenProvider(AetherPoTokenProvider(poTokenGenerator))


        YoutubeStreamExtractor.setFetchIosClient(true)
        HdrItags.install()
        ThemeSettings.init(this)
        HdrSupport.init(this)
        QualityPreference.init(this)
        PlaybackSpeed.init(this)
        AudioOnly.init(this)
        AudioTrackPreference.init(this)
        CaptionPreference.init(this)
        VideoGestureSettings.init(this)
        PlayerControlSettings.init(this)
        PipSettings.init(this)
        MiniPlayerSettings.init(this)
        ShortsSuggestionSettings.init(this)
        ChannelHomeSettings.init(this)
        PrivacyPrefs.init(this)
        LyricsPrefs.init(this)
        ResumeStore.init(this)
        Account.init(this)
        SponsorBlock.init(this)
        SearchHistory.init(this)
        Downloads.init(this)

        getSystemService(android.net.ConnectivityManager::class.java)?.registerDefaultNetworkCallback(
            object : android.net.ConnectivityManager.NetworkCallback() {
                private var last: android.net.Network? = null
                override fun onAvailable(network: android.net.Network) {
                    if (last != null && last != network) StreamCache.invalidateAll()
                    last = network
                }
            },
        )
    }


    override fun newImageLoader(): ImageLoader = ImageLoader.Builder(this)
        .crossfade(180)
        .memoryCache { MemoryCache.Builder(this).maxSizePercent(0.25).build() }
        .build()
}
