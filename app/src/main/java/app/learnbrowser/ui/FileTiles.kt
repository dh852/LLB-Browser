package app.learnbrowser.ui

import android.content.Context
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.ImageDecoder
import android.media.MediaMetadataRetriever
import android.os.Build
import android.util.LruCache
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Checkbox
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.produceState
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import app.learnbrowser.R
import app.learnbrowser.files.Entry
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

/** A square with a picture or an icon, and the name below. [isChosen] is null while nothing is being chosen. */
@Composable
internal fun FileTile(
    name: String, note: String, modifier: Modifier = Modifier, isChosen: Boolean? = null, isFresh: Boolean = false,
    onClick: () -> Unit, onLongClick: (() -> Unit)? = null, menu: (@Composable () -> Unit)? = null, face: @Composable () -> Unit,
) = Column(
    modifier.clip(TILE).combinedClickable(role = Role.Button, onLongClick = onLongClick, onClick = onClick),
) {
    val edge = if (isChosen == true) Modifier.border(3.dp, MaterialTheme.colorScheme.primary, TILE) else Modifier
    Box(Modifier.fillMaxWidth().aspectRatio(1.35f).then(edge).padding(if (isChosen == true) 5.dp else 0.dp).clip(TILE)) {
        face()
        if (isFresh && isChosen == null) Text(
            stringResource(R.string.file_new),
            Modifier.align(Alignment.TopEnd).padding(8.dp).background(MaterialTheme.colorScheme.primary, RoundedCornerShape(8.dp)).padding(horizontal = 8.dp, vertical = 3.dp),
            color = MaterialTheme.colorScheme.onPrimary, style = MaterialTheme.typography.labelMedium,
        )
        if (isChosen != null) {
            Box(Modifier.align(Alignment.TopEnd).padding(8.dp).background(MaterialTheme.colorScheme.surface.copy(alpha = 0.7f), RoundedCornerShape(6.dp))) {
                Checkbox(isChosen, onCheckedChange = null, Modifier.padding(2.dp))
            }
        }
    }
    Row(Modifier.heightIn(min = 56.dp).padding(start = 4.dp), verticalAlignment = Alignment.CenterVertically) {
        Column(Modifier.weight(1f)) {
            Text(name, maxLines = 1, overflow = TextOverflow.Ellipsis, style = MaterialTheme.typography.bodyLarge)
            Text(note, maxLines = 1, overflow = TextOverflow.Ellipsis, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
        }
        menu?.invoke()
    }
}

private val TILE = RoundedCornerShape(18.dp)

/** The first things in a folder: a big one and two small ones. */
@Composable
internal fun FolderFace(inside: List<Entry>, icon: Int = R.drawable.ic_folder) {
    if (inside.isEmpty()) return IconFace(icon, 48)
    Row(Modifier.fillMaxSize(), Arrangement.spacedBy(2.dp)) {
        Box(Modifier.weight(1.2f).fillMaxHeight()) { FileFace(inside[0], 32) }
        Column(Modifier.weight(1f).fillMaxHeight(), Arrangement.spacedBy(2.dp)) {
            for (i in 1..2) Box(Modifier.weight(1f).fillMaxWidth()) {
                inside.getOrNull(i)?.let { FileFace(it, 24) } ?: Box(Modifier.fillMaxSize().background(MaterialTheme.colorScheme.surfaceContainerHigh))
            }
        }
    }
}

@Composable
internal fun FileFace(entry: Entry, iconSize: Int = 48) {
    val picture = thumbnail(entry)
    if (picture != null) {
        Image(picture.asImageBitmap(), null, Modifier.fillMaxSize(), contentScale = ContentScale.Crop)
        if (entry.isVideo) Box(Modifier.fillMaxSize(), Alignment.Center) {
            Icon(
                painterResource(R.drawable.ic_play), null, Modifier.background(Color.Black.copy(alpha = 0.5f), RoundedCornerShape(50)).padding(4.dp).size((iconSize / 2).dp),
                tint = Color.White,
            )
        }
    } else IconFace(
        when {
            entry.isFolder -> R.drawable.ic_folder
            entry.isBook -> R.drawable.ic_book
            entry.isSound -> R.drawable.ic_headphones
            else -> R.drawable.ic_file
        },
        iconSize,
    )
}

@Composable
internal fun IconFace(icon: Int, size: Int) = Box(Modifier.fillMaxSize().background(MaterialTheme.colorScheme.secondaryContainer), Alignment.Center) {
    Icon(painterResource(icon), null, Modifier.size(size.dp), tint = MaterialTheme.colorScheme.primary)
}

private val thumbnails = object : LruCache<String, Bitmap>(24 * 1024 * 1024) {
    override fun sizeOf(key: String, value: Bitmap) = value.byteCount
}

@Composable
private fun thumbnail(entry: Entry): Bitmap? {
    if (!entry.isPicture && !entry.isVideo) return null
    val context = LocalContext.current
    val key = "${entry.key} ${entry.time} ${entry.size}"
    val picture by produceState(thumbnails[key], key) {
        if (value == null) value = withContext(Dispatchers.IO) { load(context, entry) }?.also { thumbnails.put(key, it) }
    }
    return picture
}

private const val SIDE = 360

/** Null for files that are broken or of an unknown kind. */
private fun load(context: Context, entry: Entry): Bitmap? = try {
    val address = entry.address
    val files = context.contentResolver
    when {
        address == null -> null
        entry.isVideo -> {
            val video = MediaMetadataRetriever()
            try {
                video.setDataSource(context, address)
                if (Build.VERSION.SDK_INT >= 27) video.getScaledFrameAtTime(-1, MediaMetadataRetriever.OPTION_CLOSEST_SYNC, SIDE, SIDE) else video.frameAtTime
            } finally {
                video.release()
            }
        }
        // It also turns photos the right way up.
        Build.VERSION.SDK_INT >= 28 -> ImageDecoder.decodeBitmap(ImageDecoder.createSource(files, address)) { decoder, info, _ ->
            decoder.setTargetSampleSize((minOf(info.size.width, info.size.height) / SIDE).coerceAtLeast(1))
            decoder.allocator = ImageDecoder.ALLOCATOR_SOFTWARE
        }
        else -> {
            val bounds = BitmapFactory.Options().apply { inJustDecodeBounds = true }
            files.openInputStream(address).use { BitmapFactory.decodeStream(it, null, bounds) }
            val options = BitmapFactory.Options().apply { inSampleSize = (minOf(bounds.outWidth, bounds.outHeight) / SIDE).coerceAtLeast(1) }
            files.openInputStream(address).use { BitmapFactory.decodeStream(it, null, options) }
        }
    }
} catch (_: Exception) {
    null
} catch (_: OutOfMemoryError) {
    null
}
