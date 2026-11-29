package id.nexsora.ui

import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.activity.result.PickVisualMediaRequest
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.ui.Modifier
import androidx.lifecycle.viewmodel.compose.viewModel
import androidx.lifecycle.viewmodel.initializer
import androidx.lifecycle.viewmodel.viewModelFactory
import androidx.navigation.compose.NavHost
import androidx.navigation.compose.composable
import androidx.navigation.compose.rememberNavController
import id.nexsora.NexsoraApplication
import id.nexsora.tools.android.MediaPickerHost
import id.nexsora.tools.android.PickType
import id.nexsora.ui.chat.ChatScreen
import id.nexsora.ui.chat.ChatViewModel
import id.nexsora.ui.chat.SessionsScreen
import id.nexsora.ui.settings.SettingsScreen
import id.nexsora.ui.theme.NexsoraTheme

class MainActivity : ComponentActivity(), MediaPickerHost {

    private val container by lazy { (application as NexsoraApplication).container }

    // Android Photo Picker: pengguna memilih satu item, aplikasi hanya mendapat URI item itu.
    private val pickMedia = registerForActivityResult(ActivityResultContracts.PickVisualMedia()) { uri ->
        container.bridge.onMediaPicked(uri)
    }

    override fun launchPicker(type: PickType) {
        val media = when (type) {
            PickType.IMAGE -> ActivityResultContracts.PickVisualMedia.ImageOnly
            PickType.VIDEO -> ActivityResultContracts.PickVisualMedia.VideoOnly
        }
        pickMedia.launch(PickVisualMediaRequest(media))
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        enableEdgeToEdge()
        container.bridge.attach(this, this)

        setContent {
            NexsoraTheme {
                Surface(Modifier.fillMaxSize().statusBarsPadding(), color = MaterialTheme.colorScheme.background) {
                    val nav = rememberNavController()
                    val chatVm: ChatViewModel = viewModel(factory = viewModelFactory { initializer { ChatViewModel(container) } })
                    NavHost(nav, startDestination = "chat") {
                        composable("chat") {
                            ChatScreen(
                                chatVm,
                                onOpenSettings = { nav.navigate("settings") },
                                onOpenSessions = { nav.navigate("sessions") },
                            )
                        }
                        composable("sessions") { SessionsScreen(chatVm) { nav.popBackStack() } }
                        composable("settings") { SettingsScreen(container) { nav.popBackStack() } }
                    }
                }
            }
        }
    }

    override fun onDestroy() {
        container.bridge.detach(this)
        if (isFinishing) container.tts.stop()
        super.onDestroy()
    }
}
