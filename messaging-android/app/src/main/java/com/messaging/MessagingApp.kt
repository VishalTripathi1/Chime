package com.messaging

import android.app.Application
import dagger.hilt.android.HiltAndroidApp
import timber.log.Timber

/**
 * MessagingApp - Application entry point
 * 
 * Initializes:
 * - Hilt dependency injection
 * - Timber logging
 * - Firebase Cloud Messaging
 */
@HiltAndroidApp
class MessagingApp : Application(), coil.ImageLoaderFactory {
    @javax.inject.Inject lateinit var attachmentHttpClient: okhttp3.OkHttpClient

    override fun newImageLoader(): coil.ImageLoader = coil.ImageLoader.Builder(this)
        .okHttpClient(attachmentHttpClient)
        // Authenticated image URLs must not return a previous account's cached response.
        .memoryCachePolicy(coil.request.CachePolicy.DISABLED)
        .diskCachePolicy(coil.request.CachePolicy.DISABLED)
        .build()


    override fun onCreate() {
        super.onCreate()
        
        // Initialize Timber logging
        if (BuildConfig.DEBUG) {
            Timber.plant(Timber.DebugTree())
        }
        
        Timber.d("MessagingApp initialized")
    }
}
