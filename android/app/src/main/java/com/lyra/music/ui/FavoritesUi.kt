package com.lyra.music.ui

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.Label
import androidx.compose.material.icons.filled.CheckCircle
import androidx.compose.material.icons.filled.Favorite
import androidx.compose.material.icons.filled.FolderOpen
import androidx.compose.material.icons.filled.Inbox
import androidx.compose.material.icons.outlined.RadioButtonUnchecked
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import com.lyra.music.AppContainer
import com.lyra.music.PendingFavorite
import com.lyra.music.core.FavoriteCategory
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.launch

/** Which slice of the personal favorites is currently shown on the "我的" tab. */
sealed interface FavFilter {
    data object All : FavFilter
    /** The built-in default category: every favorite without an explicit category_id. */
    data object Default : FavFilter
    data class Category(val id: Long) : FavFilter
}

const val MAX_CATEGORY_NAME_LENGTH = 24
/** Built-in "默认收藏夹" (virtual, never stored in favorite_categories). */
const val DEFAULT_CATEGORY_ID = 0L
const val DEFAULT_CATEGORY_NAME = "默认收藏夹"

/** Collapses whitespace, matching the server-side normalisation. */
fun normalizeCategoryName(raw: String): String = raw.trim().replace(Regex("\\s+"), " ")

fun categoryNameError(raw: String): String? {
    val name = normalizeCategoryName(raw)
    return when {
        name.isEmpty() -> "分类名称不能为空"
        name.codePointCount(0, name.length) > MAX_CATEGORY_NAME_LENGTH -> "分类名称最多 $MAX_CATEGORY_NAME_LENGTH 个字符"
        else -> null
    }
}

fun matchesFavFilter(itemCategoryId: Long?, filter: FavFilter): Boolean = when (filter) {
    FavFilter.All -> true
    FavFilter.Default -> itemCategoryId == null
    is FavFilter.Category -> itemCategoryId == filter.id
}

/** The built-in default category returned first by the server (id 0, is_default). */
fun defaultCategory(categories: List<FavoriteCategory>): FavoriteCategory? =
    categories.firstOrNull { it.isDefault || it.id == DEFAULT_CATEGORY_ID }

/** User-created categories only; the default one is rendered separately. */
fun customCategories(categories: List<FavoriteCategory>): List<FavoriteCategory> =
    categories.filter { !it.isDefault && it.id != DEFAULT_CATEGORY_ID }

/** Display name for an item's category id; null maps to the default category's name. */
fun categoryDisplayName(categories: List<FavoriteCategory>, categoryId: Long?): String {
    val id = categoryId ?: DEFAULT_CATEGORY_ID
    return categories.firstOrNull { it.id == id }?.name ?: DEFAULT_CATEGORY_NAME
}

/** Normalises a picked category id: null / 0 / negative all mean the default category (null). */
fun resolveFavoriteCategoryId(categoryId: Long?): Long? = categoryId?.takeIf { it > 0 }

/** What the category picker is currently moving. [kind] is "track", "album" or "folder". */
data class FavPick(val kind: String, val refId: Long, val title: String, val currentCategoryId: Long?)

/** Create / rename dialog for a favorite category; runs the suspend [onSubmit] and surfaces server errors inline. */
@Composable
fun CategoryNameDialog(
    title: String,
    confirmLabel: String,
    initial: String = "",
    onDismiss: () -> Unit,
    onSubmit: suspend (String) -> Unit,
) {
    var text by remember { mutableStateOf(initial) }
    var error by remember { mutableStateOf<String?>(null) }
    var busy by remember { mutableStateOf(false) }
    val scope = rememberCoroutineScope()
    val normalized = normalizeCategoryName(text)
    val used = if (normalized.isEmpty()) 0 else normalized.codePointCount(0, normalized.length)

    AlertDialog(
        onDismissRequest = { if (!busy) onDismiss() },
        title = { Text(title) },
        text = {
            OutlinedTextField(
                value = text,
                onValueChange = {
                    if (it.length <= 96) {
                        text = it
                        error = null
                    }
                },
                singleLine = true,
                placeholder = { Text("例如：深夜循环") },
                isError = error != null,
                supportingText = {
                    Text(error ?: "$used/$MAX_CATEGORY_NAME_LENGTH")
                },
                modifier = Modifier.fillMaxWidth(),
            )
        },
        confirmButton = {
            TextButton(
                enabled = !busy,
                onClick = {
                    val name = normalizeCategoryName(text)
                    val err = categoryNameError(name)
                    if (err != null) {
                        error = err
                        return@TextButton
                    }
                    busy = true
                    scope.launch {
                        try {
                            onSubmit(name)
                            onDismiss()
                        } catch (e: CancellationException) {
                            throw e
                        } catch (e: Exception) {
                            error = AppContainer.describeError(e)
                            busy = false
                        }
                    }
                },
            ) { Text(confirmLabel) }
        },
        dismissButton = { TextButton(onClick = onDismiss, enabled = !busy) { Text("取消") } },
    )
}

/** Dialog listing 默认收藏夹 + every custom category, with inline "新建并归入". */
@Composable
fun CategoryPickerDialog(
    pick: FavPick,
    categories: List<FavoriteCategory>,
    onDismiss: () -> Unit,
    onAssign: (Long?) -> Unit,
    onCreate: suspend (String) -> FavoriteCategory,
) {
    var newName by remember { mutableStateOf("") }
    var error by remember { mutableStateOf<String?>(null) }
    var busy by remember { mutableStateOf(false) }
    val scope = rememberCoroutineScope()

    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text("移动到分类") },
        text = {
            Column(Modifier.heightIn(max = 420.dp).verticalScroll(rememberScrollState())) {
                Text(
                    pick.title,
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
                Spacer(Modifier.height(8.dp))
                val def = defaultCategory(categories)
                PickerRow(def?.name ?: DEFAULT_CATEGORY_NAME, def?.itemCount, pick.currentCategoryId == null, leading = Icons.Filled.Inbox) {
                    onAssign(null)
                    onDismiss()
                }
                customCategories(categories).forEach { cat ->
                    PickerRow(cat.name, cat.itemCount, pick.currentCategoryId == cat.id, leading = Icons.Filled.FolderOpen) {
                        onAssign(cat.id)
                        onDismiss()
                    }
                }
                Spacer(Modifier.height(10.dp))
                DividerLine()
                Spacer(Modifier.height(10.dp))
                OutlinedTextField(
                    value = newName,
                    onValueChange = {
                        if (it.length <= 96) {
                            newName = it
                            error = null
                        }
                    },
                    singleLine = true,
                    placeholder = { Text("新建分类，例如：深夜循环") },
                    isError = error != null,
                    supportingText = error?.let { msg -> { Text(msg) } },
                    modifier = Modifier.fillMaxWidth(),
                )
                TextButton(
                    enabled = !busy,
                    onClick = {
                        val name = normalizeCategoryName(newName)
                        val err = categoryNameError(name)
                        if (err != null) {
                            error = err
                            return@TextButton
                        }
                        busy = true
                        scope.launch {
                            try {
                                val cat = onCreate(name)
                                onAssign(cat.id)
                                onDismiss()
                            } catch (e: CancellationException) {
                                throw e
                            } catch (e: Exception) {
                                error = AppContainer.describeError(e)
                                busy = false
                            }
                        }
                    },
                ) { Text("新建并归入") }
            }
        },
        confirmButton = { TextButton(onClick = onDismiss) { Text("关闭") } },
    )
}

/**
 * "收藏到分类" dialog shown for every new favorite: the item is filed into the
 * chosen category in one request. Picking nothing (or the default row / confirm
 * button) puts it into the built-in 默认收藏夹.
 */
@Composable
fun FavoritePickerDialog(
    pick: PendingFavorite,
    categories: List<FavoriteCategory>,
    onDismiss: () -> Unit,
    onPick: (Long?) -> Unit,
    onCreate: suspend (String) -> FavoriteCategory,
) {
    var newName by remember { mutableStateOf("") }
    var error by remember { mutableStateOf<String?>(null) }
    var busy by remember { mutableStateOf(false) }
    val scope = rememberCoroutineScope()
    val def = defaultCategory(categories)
    val defName = def?.name ?: DEFAULT_CATEGORY_NAME
    val kindLabel = when (pick.kind) {
        "album" -> "专辑"
        "folder" -> "文件夹"
        else -> "歌曲"
    }

    AlertDialog(
        onDismissRequest = { if (!busy) onDismiss() },
        title = { Text("收藏到分类") },
        text = {
            Column(Modifier.heightIn(max = 460.dp).verticalScroll(rememberScrollState())) {
                Text(
                    "把${kindLabel}「${pick.title}」放进哪个收藏夹？不选就放进「$defName」。",
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    maxLines = 2,
                    overflow = TextOverflow.Ellipsis,
                )
                Spacer(Modifier.height(8.dp))
                PickerRow(defName, def?.itemCount, false, leading = Icons.Filled.Inbox) {
                    onPick(null)
                    onDismiss()
                }
                customCategories(categories).forEach { cat ->
                    PickerRow(cat.name, cat.itemCount, false, leading = Icons.Filled.FolderOpen) {
                        onPick(cat.id)
                        onDismiss()
                    }
                }
                Spacer(Modifier.height(10.dp))
                DividerLine()
                Spacer(Modifier.height(10.dp))
                OutlinedTextField(
                    value = newName,
                    onValueChange = {
                        if (it.length <= 96) {
                            newName = it
                            error = null
                        }
                    },
                    singleLine = true,
                    placeholder = { Text("新建分类并直接收藏，例如：深夜循环") },
                    isError = error != null,
                    supportingText = error?.let { msg -> { Text(msg) } },
                    modifier = Modifier.fillMaxWidth(),
                )
                TextButton(
                    enabled = !busy,
                    onClick = {
                        val name = normalizeCategoryName(newName)
                        val err = categoryNameError(name)
                        if (err != null) {
                            error = err
                            return@TextButton
                        }
                        busy = true
                        scope.launch {
                            try {
                                val cat = onCreate(name)
                                onPick(cat.id)
                                onDismiss()
                            } catch (e: CancellationException) {
                                throw e
                            } catch (e: Exception) {
                                error = AppContainer.describeError(e)
                                busy = false
                            }
                        }
                    },
                ) { Text("新建并收藏") }
            }
        },
        confirmButton = {
            TextButton(enabled = !busy, onClick = {
                onPick(null)
                onDismiss()
            }) { Text("收藏到$defName") }
        },
        dismissButton = { TextButton(onClick = onDismiss, enabled = !busy) { Text("取消") } },
    )
}

@Composable
private fun PickerRow(label: String, count: Int?, selected: Boolean, leading: ImageVector? = null, onClick: () -> Unit) {
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(12.dp))
            .background(if (selected) MaterialTheme.colorScheme.primary.copy(alpha = 0.10f) else Color.Transparent)
            .clickable(onClick = onClick)
            .padding(horizontal = 10.dp, vertical = 11.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Icon(
            imageVector = leading ?: if (selected) Icons.Filled.CheckCircle else Icons.Outlined.RadioButtonUnchecked,
            contentDescription = null,
            tint = if (leading != null || selected) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.outline,
            modifier = Modifier.size(20.dp),
        )
        Spacer(Modifier.width(10.dp))
        Text(
            label,
            style = MaterialTheme.typography.bodyLarge,
            fontWeight = if (selected) FontWeight.SemiBold else FontWeight.Normal,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
            modifier = Modifier.weight(1f),
        )
        if (count != null) {
            Spacer(Modifier.width(8.dp))
            Text("$count 项", style = MaterialTheme.typography.labelMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
        }
    }
}

/** One favorited album / folder row on the "我的" tab with categorize and un-favorite actions. */
@Composable
fun FavoriteRow(
    coverUrl: String?,
    seed: Int,
    corner: Dp,
    title: String,
    subtitle: String,
    categoryName: String?,
    onClick: () -> Unit,
    onCategorize: () -> Unit,
    onUnfavorite: () -> Unit,
    unfavoriteLabel: String,
) {
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .clickable(onClick = onClick)
            .padding(start = 16.dp, end = 4.dp, top = 7.dp, bottom = 7.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        CoverArt(url = coverUrl, modifier = Modifier.size(52.dp), corner = corner, seed = seed)
        Spacer(Modifier.width(12.dp))
        Column(Modifier.weight(1f)) {
            Text(
                title,
                style = MaterialTheme.typography.bodyLarge,
                fontWeight = FontWeight.Medium,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
            Spacer(Modifier.height(1.dp))
            Row(verticalAlignment = Alignment.CenterVertically) {
                Text(
                    subtitle,
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                    modifier = Modifier.weight(1f, fill = false),
                )
                if (categoryName != null) {
                    Spacer(Modifier.width(6.dp))
                    Surface(color = Accent.copy(alpha = 0.14f), shape = RoundedCornerShape(50)) {
                        Text(
                            categoryName,
                            color = Accent,
                            style = MaterialTheme.typography.labelSmall,
                            fontWeight = FontWeight.SemiBold,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                            modifier = Modifier.widthIn(max = 108.dp).padding(horizontal = 8.dp, vertical = 2.dp),
                        )
                    }
                }
            }
        }
        IconButton(onClick = onCategorize) {
            Icon(
                Icons.AutoMirrored.Filled.Label,
                contentDescription = "移动到分类",
                tint = MaterialTheme.colorScheme.onSurfaceVariant,
                modifier = Modifier.size(20.dp),
            )
        }
        IconButton(onClick = onUnfavorite) {
            Icon(Icons.Filled.Favorite, contentDescription = unfavoriteLabel, tint = Accent, modifier = Modifier.size(20.dp))
        }
    }
}
