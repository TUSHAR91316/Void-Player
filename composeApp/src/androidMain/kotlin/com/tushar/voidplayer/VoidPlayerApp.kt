package com.tushar.voidplayer

import android.app.Application
import com.tushar.voidplayer.player.AndroidAudioPlayer
import com.tushar.voidplayer.data.AndroidSongRepository
import com.tushar.voidplayer.data.LibraryStore

class VoidPlayerApp : Application() {
    
    lateinit var player: AndroidAudioPlayer
        private set
        
    lateinit var repository: AndroidSongRepository
        private set

    lateinit var libraryStore: LibraryStore
        private set

    override fun onCreate() {
        super.onCreate()
        instance = this
        AndroidBuildInfo.init(this)
        com.tushar.voidplayer.utils.LrclibApi.appVersion = AndroidBuildInfo.versionName
        player = AndroidAudioPlayer(this)
        repository = AndroidSongRepository(this)
        libraryStore = LibraryStore(repository)
    }

    companion object {
        lateinit var instance: VoidPlayerApp
            private set
    }
}
