package io.github.devjardins.sidespeed.companion.desktop

import java.awt.FileDialog
import java.awt.Frame
import java.io.File
import javax.swing.JFileChooser
import javax.swing.filechooser.FileNameExtensionFilter

/**
 * Picks or saves the JSON file a source list import or export uses. Built like
 * [DesktopInstallPicker.pickFile]: a Swing chooser on Linux, a `FileDialog` elsewhere,
 * with no dialog title text and a `*.json` filter.
 */
object DesktopSourceListFiles {
    /** The file name offered when the TV's sources are exported. */
    const val SOURCE_LIST_FILE_NAME = "sidespeed-sources.json"

    /** Shows the system file picker. Returns the chosen file, or null if cancelled. */
    fun pickJson(parent: Frame?): File? {
        if (isLinux()) {
            val chooser = JFileChooser().apply {
                isAcceptAllFileFilterUsed = false
                fileFilter = FileNameExtensionFilter("json", "json")
            }
            return if (chooser.showOpenDialog(parent) == JFileChooser.APPROVE_OPTION) {
                chooser.selectedFile
            } else {
                null
            }
        }
        // No title: any text here would be English only.
        val dialog = FileDialog(parent, "", FileDialog.LOAD)
        dialog.setFilenameFilter { _, name -> isJsonFileName(name) }
        dialog.isVisible = true
        val name = dialog.file ?: return null
        return File(dialog.directory ?: return null, name)
    }

    /** Shows the system save dialog suggesting [suggested]. Returns the file, or null if cancelled. */
    fun saveJson(parent: Frame?, suggested: String): File? {
        if (isLinux()) {
            val chooser = JFileChooser().apply {
                isAcceptAllFileFilterUsed = false
                fileFilter = FileNameExtensionFilter("json", "json")
                selectedFile = File(suggested)
            }
            return if (chooser.showSaveDialog(parent) == JFileChooser.APPROVE_OPTION) {
                chooser.selectedFile
            } else {
                null
            }
        }
        // No title: any text here would be English only.
        val dialog = FileDialog(parent, "", FileDialog.SAVE)
        dialog.file = suggested
        dialog.isVisible = true
        val name = dialog.file ?: return null
        return File(dialog.directory ?: return null, name)
    }

    private fun isLinux(): Boolean = System.getProperty("os.name").orEmpty().lowercase().startsWith("linux")

    private fun isJsonFileName(name: String): Boolean = name.substringAfterLast('.', "").lowercase() == "json"
}
