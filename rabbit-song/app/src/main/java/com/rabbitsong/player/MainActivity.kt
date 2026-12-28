package com.rabbitsong.player

import android.graphics.Color
import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.SystemBarStyle
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.activity.viewModels
import com.rabbitsong.player.ui.RabbitAppScreen
import com.rabbitsong.player.ui.RabbitTheme

class MainActivity : ComponentActivity() {
    private val model: PlayerViewModel by viewModels()

    override fun onCreate(savedInstanceState: Bundle?) {
        enableEdgeToEdge(SystemBarStyle.dark(Color.TRANSPARENT), SystemBarStyle.dark(Color.TRANSPARENT))
        super.onCreate(savedInstanceState)
        setContent { RabbitTheme { RabbitAppScreen(model.ui) } }
    }

    override fun onStart() {
        super.onStart()
        // 每次回到 App 都檢查資料夾有沒有新歌
        Library.rescan(this)
    }
}
