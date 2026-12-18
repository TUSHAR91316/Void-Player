package com.tushar.voidplayer.desktop

import java.awt.FileDialog
import java.awt.Frame
import java.io.File
import javax.swing.JFileChooser
import javax.swing.SwingUtilities
import javax.swing.filechooser.FileNameExtensionFilter

internal object LinuxFilePickers {

    private sealed interface DialogResult {
        data class Selected(val path: String) : DialogResult
        data object Cancelled : DialogResult
        data object Unavailable : DialogResult
    }

    fun pickFolder(initialDir: File = XdgPaths.musicDir): File? {
        // Prefer GTK/portal native directory dialog via zenity when available on Linux/Flatpak.
        when (val res = runCommandDialog(listOf("zenity", "--file-selection", "--directory", "--title=Select Music Folder"))) {
            is DialogResult.Selected -> {
                val f = File(res.path)
                if (f.exists() && f.isDirectory) return f
                return null
            }
            DialogResult.Cancelled -> return null
            DialogResult.Unavailable -> Unit
        }

        var chosen: File? = null
        val action = Runnable {
            val chooser = JFileChooser(initialDir).apply {
                fileSelectionMode = JFileChooser.DIRECTORIES_ONLY
                dialogTitle = "Select Music Folder"
            }
            if (chooser.showOpenDialog(null) == JFileChooser.APPROVE_OPTION) {
                chosen = chooser.selectedFile
            }
        }
        if (SwingUtilities.isEventDispatchThread()) action.run() else SwingUtilities.invokeAndWait(action)
        return chosen
    }

    fun pickOpenFile(title: String, extensions: List<String>): File? {
        val filterArg = "--file-filter=${extensions.joinToString(" ") { "*.$it" }}"
        when (val res = runCommandDialog(listOf("zenity", "--file-selection", "--title=$title", filterArg))) {
            is DialogResult.Selected -> {
                val f = File(res.path)
                if (f.exists() && f.isFile) return f
                return null
            }
            DialogResult.Cancelled -> return null
            DialogResult.Unavailable -> Unit
        }

        var chosen: File? = null
        val action = Runnable {
            val chooser = JFileChooser(XdgPaths.musicDir).apply {
                dialogTitle = title
                fileFilter = FileNameExtensionFilter(extensions.joinToString(", "), *extensions.toTypedArray())
            }
            if (chooser.showOpenDialog(null) == JFileChooser.APPROVE_OPTION) {
                chosen = chooser.selectedFile
            }
        }
        if (SwingUtilities.isEventDispatchThread()) action.run() else SwingUtilities.invokeAndWait(action)
        return chosen
    }

    fun pickSaveFile(title: String, defaultName: String): File? {
        when (val res = runCommandDialog(listOf("zenity", "--file-selection", "--save", "--confirm-overwrite", "--title=$title", "--filename=$defaultName"))) {
            is DialogResult.Selected -> return File(res.path)
            DialogResult.Cancelled -> return null
            DialogResult.Unavailable -> Unit
        }

        var chosen: File? = null
        val action = Runnable {
            val dialog = FileDialog(null as Frame?, title, FileDialog.SAVE).apply {
                file = defaultName
                isVisible = true
            }
            if (dialog.directory != null && dialog.file != null) {
                chosen = File(dialog.directory, dialog.file)
            }
        }
        if (SwingUtilities.isEventDispatchThread()) action.run() else SwingUtilities.invokeAndWait(action)
        return chosen
    }

    private fun runCommandDialog(command: List<String>): DialogResult {
        return try {
            val process = ProcessBuilder(command)
                .redirectError(ProcessBuilder.Redirect.DISCARD)
                .start()
            val output = process.inputStream.bufferedReader().readText().trim()
            val code = process.waitFor()
            if (code == 0 && output.isNotBlank()) {
                val first = output.lineSequence().firstOrNull()
                if (first != null) DialogResult.Selected(first) else DialogResult.Cancelled
            } else {
                DialogResult.Cancelled
            }
        } catch (_: Throwable) {
            DialogResult.Unavailable
        }
    }
}
