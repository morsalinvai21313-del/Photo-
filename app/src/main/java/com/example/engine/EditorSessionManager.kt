package com.example.engine

import android.graphics.Bitmap
import android.net.Uri
import androidx.annotation.DrawableRes
import com.example.model.EditorDocument
import com.example.model.EditorSnapshot

object EditorSessionManager {

    private var currentDocument: EditorDocument? = null

    fun getActiveDocument(): EditorDocument? = currentDocument

    fun hasActiveImage(): Boolean {
        val doc = currentDocument ?: return false
        val bmp = doc.originalPreviewBitmap
        return bmp != null && !bmp.isRecycled
    }

    fun startNewDocument(
        sourceUri: Uri?,
        @DrawableRes sourceDrawableRes: Int?,
        cachedSourceFilePath: String?,
        originalWidth: Int,
        originalHeight: Int,
        hasAlpha: Boolean,
        previewBitmap: Bitmap
    ): EditorDocument {
        val previous = currentDocument
        if (previous != null && previous.originalPreviewBitmap !== previewBitmap) {
            val prevBmp = previous.originalPreviewBitmap
            if (prevBmp != null && !prevBmp.isRecycled) {
                prevBmp.recycle()
            }
        }
        val doc = EditorDocument(
            sourceUri = sourceUri,
            sourceDrawableRes = sourceDrawableRes,
            cachedSourceFilePath = cachedSourceFilePath,
            originalWidth = originalWidth,
            originalHeight = originalHeight,
            hasAlpha = hasAlpha,
            originalPreviewBitmap = previewBitmap,
            snapshot = EditorSnapshot(),
            historyManager = EditorHistoryManager(),
            isExportedClean = true
        )
        currentDocument = doc
        return doc
    }

    fun updateActiveSnapshot(snapshot: EditorSnapshot, markDirty: Boolean = true) {
        currentDocument?.let { doc ->
            doc.snapshot = snapshot
            if (markDirty) {
                doc.isExportedClean = false
            }
        }
    }

    fun markExportedClean() {
        currentDocument?.isExportedClean = true
    }

    fun clear() {
        val bmp = currentDocument?.originalPreviewBitmap
        if (bmp != null && !bmp.isRecycled) {
            bmp.recycle()
        }
        currentDocument = null
    }
}
