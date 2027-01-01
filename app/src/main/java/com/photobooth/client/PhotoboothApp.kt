package com.photobooth.client

import android.app.Application
import androidx.hilt.work.HiltWorkerFactory
import androidx.work.Configuration
import coil.ImageLoader
import coil.ImageLoaderFactory
import com.photobooth.client.data.discovery.ServerDiscoveryManager
import com.photobooth.client.worker.UsbConnectionMonitor
import dagger.hilt.android.HiltAndroidApp
import javax.inject.Inject

@HiltAndroidApp
class PhotoboothApp : Application(), Configuration.Provider, ImageLoaderFactory {

    @Inject
    lateinit var workerFactory: HiltWorkerFactory

    @Inject
    lateinit var imageLoader: ImageLoader

    @Inject
    lateinit var serverDiscoveryManager: ServerDiscoveryManager

    @Inject
    lateinit var usbConnectionMonitor: UsbConnectionMonitor

    override fun onCreate() {
        super.onCreate()
        serverDiscoveryManager.startNetworkMonitoring()
        usbConnectionMonitor.startMonitoring()
    }

    override val workManagerConfiguration: Configuration
        get() = Configuration.Builder()
            .setWorkerFactory(workerFactory)
            .build()

    override fun newImageLoader(): ImageLoader = imageLoader
}
