package com.photobooth.client

import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import com.photobooth.client.data.local.TokenStore
import com.photobooth.client.ui.navigation.PhotoboothNavGraph
import com.photobooth.client.ui.theme.PhotoboothTheme
import dagger.hilt.android.AndroidEntryPoint
import okhttp3.OkHttpClient
import javax.inject.Inject

@AndroidEntryPoint
class MainActivity : ComponentActivity() {

    @Inject
    lateinit var tokenStore: TokenStore

    @Inject
    lateinit var okHttpClient: OkHttpClient

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        enableEdgeToEdge()
        setContent {
            PhotoboothTheme {
                PhotoboothNavGraph(
                    tokenStore = tokenStore,
                    okHttpClient = okHttpClient
                )
            }
        }
    }
}
