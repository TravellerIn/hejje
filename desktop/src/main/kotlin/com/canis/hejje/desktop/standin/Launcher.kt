package androidx.activity.compose

import android.net.Uri
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.runtime.Composable
import java.awt.FileDialog
import java.awt.Frame
import java.io.File

class Launcher(private val done: (Uri?) -> Unit) {
    /** Asks where to save, with [name] to begin with. */
    fun launch(name: String) {
        val d = FileDialog(null as Frame?, "Save", FileDialog.SAVE).apply { file = name; isVisible = true }
        done(d.file?.let { Uri(File(d.directory, it)) })
    }
}

@Composable fun rememberLauncherForActivityResult(kind: ActivityResultContracts.CreateDocument, done: (Uri?) -> Unit) = Launcher(done)
