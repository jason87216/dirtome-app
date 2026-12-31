package org.dirtome.app

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.rounded.InsertDriveFile
import androidx.compose.material.icons.rounded.Android
import androidx.compose.material.icons.rounded.Description
import androidx.compose.material.icons.rounded.Folder
import androidx.compose.material.icons.rounded.Image
import androidx.compose.material.icons.rounded.Inventory2
import androidx.compose.material.icons.rounded.Movie
import androidx.compose.material.icons.rounded.MusicNote
import androidx.compose.material.icons.rounded.Star
import androidx.compose.material.icons.rounded.StarBorder
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import java.util.Locale

private val tagSeparators = Regex("[\\s,，、]+")

internal fun Entry.tagList(): List<String> =
    tags.split(tagSeparators).filter { it.isNotBlank() }.distinct()

@Composable
internal fun lightLabel(light: String) =
    when (light) {
        "red" -> stringResource(R.string.browse_light_red)
        "yellow" -> stringResource(R.string.browse_light_yellow)
        "green" -> stringResource(R.string.browse_light_green)
        else -> stringResource(R.string.browse_light_unknown)
    }

@Composable
internal fun Entry.openLabel(): String =
    stringResource(if (directory) R.string.browse_open_folder else R.string.browse_open_file)

internal fun lightColor(light: String) =
    when (light) {
        "red" -> Color(0xFFEB4D52)
        "yellow" -> Color(0xFFE9A10B)
        "green" -> Color(0xFF119B65)
        else -> Color(0xFFA5B0C0)
    }

private data class FileLook(val icon: ImageVector, val color: Color)

private fun fileLook(name: String): FileLook =
    when (name.substringAfterLast('.', "").lowercase(Locale.ROOT)) {
        "jpg",
        "jpeg",
        "png",
        "gif",
        "webp",
        "heic",
        "bmp",
        "svg" -> FileLook(Icons.Rounded.Image, Color(0xFF1D9A70))
        "mp4",
        "mkv",
        "mov",
        "webm",
        "avi",
        "3gp" -> FileLook(Icons.Rounded.Movie, Color(0xFFE0556E))
        "mp3",
        "m4a",
        "wav",
        "flac",
        "ogg",
        "aac",
        "opus" -> FileLook(Icons.Rounded.MusicNote, Color(0xFFCB7A14))
        "pdf",
        "txt",
        "md",
        "doc",
        "docx",
        "xls",
        "xlsx",
        "ppt",
        "pptx",
        "csv" -> FileLook(Icons.Rounded.Description, Color(0xFF3B78E0))
        "apk",
        "apks",
        "xapk" -> FileLook(Icons.Rounded.Android, Color(0xFF16909A))
        "zip",
        "rar",
        "7z",
        "tar",
        "gz" -> FileLook(Icons.Rounded.Inventory2, Color(0xFF66809F))
        else -> FileLook(Icons.AutoMirrored.Rounded.InsertDriveFile, Color(0xFF71809A))
    }

@Composable
internal fun IconBadge(icon: ImageVector, color: Color, size: Dp = 42.dp) {
    Box(
        Modifier.size(size).background(color.copy(alpha = 0.14f), RoundedCornerShape(14.dp)),
        contentAlignment = Alignment.Center,
    ) {
        Icon(icon, contentDescription = null, tint = color, modifier = Modifier.size(size * 0.57f))
    }
}

@Composable
internal fun EntryIcon(entry: Entry) {
    if (entry.directory) {
        IconBadge(Icons.Rounded.Folder, MaterialTheme.colorScheme.primary)
    } else {
        val look = fileLook(entry.name)
        IconBadge(look.icon, look.color)
    }
}

@Composable
internal fun LightDot(light: String, modifier: Modifier = Modifier) {
    val label = lightLabel(light)
    Box(
        modifier.size(10.dp).background(lightColor(light), CircleShape).semantics {
            contentDescription = label
        }
    )
}

@Composable
internal fun SectionHeading(title: String, action: String? = null, onAction: () -> Unit = {}) {
    Row(
        Modifier.fillMaxWidth().heightIn(min = 48.dp).padding(top = 8.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Text(
            title,
            style = MaterialTheme.typography.titleMedium,
            fontWeight = FontWeight.Bold,
            modifier = Modifier.weight(1f).semantics { heading() },
        )
        if (action != null) TextButton(onClick = onAction) { Text(action) }
    }
}

@Composable
internal fun EntryRow(
    entry: Entry,
    prefs: UiPrefs,
    onDetails: () -> Unit,
    onOpen: () -> Unit,
    onFavorite: () -> Unit,
) {
    val secondary = MaterialTheme.colorScheme.onSurfaceVariant
    val detailsLabel = stringResource(R.string.browse_entry_details, entry.name)
    Row(
        Modifier.fillMaxWidth().heightIn(min = 64.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Box(
            Modifier.size(48.dp)
                .clip(RoundedCornerShape(14.dp))
                .clickable(
                    onClickLabel = stringResource(R.string.browse_view_details),
                    role = Role.Button,
                    onClick = onDetails,
                )
                .semantics { contentDescription = detailsLabel },
            contentAlignment = Alignment.Center,
        ) {
            PreviewIcon(entry, prefs)
        }
        Column(
            Modifier.weight(1f)
                .clip(RoundedCornerShape(12.dp))
                .clickable(onClickLabel = entry.openLabel(), onClick = onOpen)
                .heightIn(min = 52.dp)
                .padding(horizontal = 10.dp, vertical = 7.dp),
            verticalArrangement = Arrangement.Center,
        ) {
            AliasLine(entry, prefs)
            Text(
                entry.name,
                style = MaterialTheme.typography.bodyLarge,
                fontWeight = FontWeight.Medium,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
            val useAi = entry.ai.isNotBlank() && (prefs.aiFirst || entry.description.isBlank())
            val intro = if (useAi) "AI · ${entry.ai}" else entry.description
            if (prefs.intro && intro.isNotBlank()) {
                Text(
                    intro,
                    style = MaterialTheme.typography.bodySmall,
                    color = secondary,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
            }
            if (prefs.notes && entry.note.isNotBlank()) {
                Text(
                    stringResource(R.string.browse_note_line, entry.note),
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.primary,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
            }
        }
        if (prefs.showsLight(entry.light)) LightDot(entry.light, Modifier.padding(start = 4.dp))
        FavoriteButton(entry.favorite, onFavorite)
    }
}

@Composable
internal fun FavoriteButton(favorite: Boolean, onClick: () -> Unit) {
    IconButton(onClick = onClick) {
        Icon(
            if (favorite) Icons.Rounded.Star else Icons.Rounded.StarBorder,
            contentDescription =
                if (favorite) stringResource(R.string.browse_favorite_remove)
                else stringResource(R.string.browse_favorite_add),
            tint = if (favorite) Color(0xFFE29A0C) else MaterialTheme.colorScheme.outline,
        )
    }
}

@Composable
internal fun EmptyHint(icon: ImageVector, title: String, text: String) {
    Column(
        Modifier.fillMaxWidth().padding(horizontal = 24.dp, vertical = 44.dp),
        horizontalAlignment = Alignment.CenterHorizontally,
    ) {
        IconBadge(icon, MaterialTheme.colorScheme.primary, 64.dp)
        Spacer(Modifier.size(16.dp))
        Text(title, style = MaterialTheme.typography.titleMedium, textAlign = TextAlign.Center)
        Spacer(Modifier.size(6.dp))
        Text(
            text,
            style = MaterialTheme.typography.bodyMedium,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
            textAlign = TextAlign.Center,
        )
    }
}
