package net.ccbluex.documentmanager.tools

import androidx.annotation.StringRes
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.outlined.Article
import androidx.compose.material.icons.automirrored.outlined.BrandingWatermark
import androidx.compose.material.icons.automirrored.outlined.CallMerge
import androidx.compose.material.icons.automirrored.outlined.CallSplit
import androidx.compose.material.icons.automirrored.outlined.ManageSearch
import androidx.compose.material.icons.automirrored.outlined.RotateRight
import androidx.compose.material.icons.outlined.AspectRatio
import androidx.compose.material.icons.outlined.Badge
import androidx.compose.material.icons.outlined.CleaningServices
import androidx.compose.material.icons.outlined.Compress
import androidx.compose.material.icons.outlined.Crop
import androidx.compose.material.icons.outlined.DarkMode
import androidx.compose.material.icons.outlined.DeleteSweep
import androidx.compose.material.icons.outlined.Difference
import androidx.compose.material.icons.outlined.Draw
import androidx.compose.material.icons.outlined.FilterBAndW
import androidx.compose.material.icons.outlined.FormatListNumbered
import androidx.compose.material.icons.outlined.GridView
import androidx.compose.material.icons.outlined.Healing
import androidx.compose.material.icons.outlined.Image
import androidx.compose.material.icons.outlined.Info
import androidx.compose.material.icons.outlined.Layers
import androidx.compose.material.icons.outlined.LayersClear
import androidx.compose.material.icons.outlined.Lock
import androidx.compose.material.icons.outlined.LockOpen
import androidx.compose.material.icons.outlined.PhotoLibrary
import androidx.compose.material.icons.outlined.Print
import androidx.compose.material.icons.outlined.SwapHoriz
import androidx.compose.material.icons.outlined.VisibilityOff
import androidx.compose.ui.graphics.vector.ImageVector
import net.ccbluex.documentmanager.R

/** @agent claude-opus-5-5 */
enum class Group(@StringRes val title: Int) {
    PAGES(R.string.tools_group_pages),
    CONTENT(R.string.tools_group_content),
    SECURITY(R.string.tools_group_security),
    EXPORT(R.string.tools_group_export),
}

/**
 * @agent claude-opus-5-5
 * @agent claude-opus-5-6
 */
enum class Tool(val group: Group?, @StringRes val title: Int, @StringRes val summary: Int, val icon: ImageVector) {
    ROTATE(Group.PAGES, R.string.tools_rotate, R.string.tools_rotate_summary, Icons.AutoMirrored.Outlined.RotateRight),
    REORDER(Group.PAGES, R.string.tools_reorder, R.string.tools_reorder_summary, Icons.Outlined.SwapHoriz),
    REMOVE_PAGES(
        Group.PAGES,
        R.string.tools_remove_pages,
        R.string.tools_remove_pages_summary,
        Icons.Outlined.DeleteSweep,
    ),
    SPLIT(Group.PAGES, R.string.tools_split, R.string.tools_split_summary, Icons.AutoMirrored.Outlined.CallSplit),
    CROP(Group.PAGES, R.string.tools_crop, R.string.tools_crop_summary, Icons.Outlined.Crop),
    RESIZE(Group.PAGES, R.string.tools_resize, R.string.tools_resize_summary, Icons.Outlined.AspectRatio),
    NUMBERS(Group.PAGES, R.string.tools_numbers, R.string.tools_numbers_summary, Icons.Outlined.FormatListNumbered),
    ID_COPY(Group.PAGES, R.string.tools_id_copy, R.string.tools_id_copy_summary, Icons.Outlined.Badge),
    FILL_IN(Group.CONTENT, R.string.tools_fill_in, R.string.tools_fill_in_summary, Icons.Outlined.Draw),
    WATERMARK(
        Group.CONTENT,
        R.string.tools_watermark,
        R.string.tools_watermark_summary,
        Icons.AutoMirrored.Outlined.BrandingWatermark,
    ),
    COMPRESS(Group.CONTENT, R.string.tools_compress, R.string.tools_compress_summary, Icons.Outlined.Compress),
    GRAYSCALE(Group.CONTENT, R.string.tools_grayscale, R.string.tools_grayscale_summary, Icons.Outlined.FilterBAndW),
    DARK(Group.CONTENT, R.string.tools_dark, R.string.tools_dark_summary, Icons.Outlined.DarkMode),
    SEARCHABLE(
        Group.CONTENT,
        R.string.tools_searchable,
        R.string.tools_searchable_summary,
        Icons.AutoMirrored.Outlined.ManageSearch,
    ),
    FLATTEN(Group.CONTENT, R.string.tools_flatten, R.string.tools_flatten_summary, Icons.Outlined.Layers),
    REMOVE_COMMENTS(
        Group.CONTENT,
        R.string.tools_remove_comments,
        R.string.tools_remove_comments_summary,
        Icons.Outlined.LayersClear,
    ),
    REPAIR(Group.CONTENT, R.string.tools_repair, R.string.tools_repair_summary, Icons.Outlined.Healing),
    BLACK_OUT(Group.SECURITY, R.string.tools_blackout, R.string.tools_blackout_summary, Icons.Outlined.VisibilityOff),
    PROTECT(Group.SECURITY, R.string.tools_protect, R.string.tools_protect_summary, Icons.Outlined.Lock),
    UNLOCK(Group.SECURITY, R.string.tools_unlock, R.string.tools_unlock_summary, Icons.Outlined.LockOpen),
    SANITIZE(Group.SECURITY, R.string.tools_sanitize, R.string.tools_sanitize_summary, Icons.Outlined.CleaningServices),
    METADATA(Group.SECURITY, R.string.tools_metadata, R.string.tools_metadata_summary, Icons.Outlined.Info),
    TO_IMAGES(Group.EXPORT, R.string.tools_to_images, R.string.tools_to_images_summary, Icons.Outlined.Image),
    EXTRACT_IMAGES(
        Group.EXPORT,
        R.string.tools_extract_images,
        R.string.tools_extract_images_summary,
        Icons.Outlined.PhotoLibrary,
    ),
    TO_TEXT(Group.EXPORT, R.string.tools_to_text, R.string.tools_to_text_summary, Icons.AutoMirrored.Outlined.Article),
    OVERVIEW(Group.EXPORT, R.string.tools_overview, R.string.tools_overview_summary, Icons.Outlined.GridView),
    PRINT(Group.EXPORT, R.string.tools_print, R.string.tools_print_summary, Icons.Outlined.Print),
    MERGE(null, R.string.tools_merge, R.string.tools_merge_summary, Icons.AutoMirrored.Outlined.CallMerge),
    COMPARE(null, R.string.tools_compare, R.string.tools_compare_summary, Icons.Outlined.Difference);

    companion object {
        val forSeveral: List<Tool> = listOf(MERGE, COMPARE, OVERVIEW, ID_COPY)
        val forTwo: List<Tool> = listOf(COMPARE, ID_COPY)
        val forOthers: List<Tool> = listOf(BLACK_OUT, ID_COPY)
    }
}
