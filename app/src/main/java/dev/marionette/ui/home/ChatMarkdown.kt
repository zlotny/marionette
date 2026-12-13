package dev.marionette.ui.home

import dev.marionette.ui.components.ContentDirection
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.mikepenz.markdown.compose.components.markdownComponents
import com.mikepenz.markdown.compose.elements.MarkdownTable
import com.mikepenz.markdown.compose.elements.MarkdownTableHeader
import com.mikepenz.markdown.compose.elements.MarkdownTableRow
import com.mikepenz.markdown.m3.Markdown
import com.mikepenz.markdown.m3.elements.MarkdownCheckBox
import com.mikepenz.markdown.m3.markdownTypography
import com.mikepenz.markdown.model.markdownDimens
import com.mikepenz.markdown.compose.LocalMarkdownDimens
import org.intellij.markdown.flavours.gfm.GFMElementTypes
import org.intellij.markdown.flavours.gfm.GFMTokenTypes

@Composable
fun ChatMarkdown(content: String, modifier: Modifier = Modifier) = ContentDirection(content) {
    val type = MaterialTheme.typography
    Markdown(
        content,
        modifier = modifier,
        typography = markdownTypography(
            h1 = type.titleLarge.copy(fontWeight = FontWeight.SemiBold),
            h2 = type.titleMedium.copy(fontWeight = FontWeight.SemiBold),
            h3 = type.titleSmall.copy(fontWeight = FontWeight.SemiBold),
            h4 = type.titleSmall,
            h5 = type.bodyLarge.copy(fontWeight = FontWeight.SemiBold),
            h6 = type.bodyLarge.copy(fontWeight = FontWeight.SemiBold),
            table = type.bodyMedium,
        ),
        dimens = markdownDimens(tableCellWidth = TABLE_CELL_WIDTH, tableCellPadding = 10.dp),
        components = markdownComponents(
            checkbox = { MarkdownCheckBox(it.content, it.node, it.typography.text) },
            table = { model ->
                BoxWithConstraints {
                    val columns = model.node.children.firstOrNull { it.type == GFMElementTypes.HEADER }?.children?.count { it.type == GFMTokenTypes.CELL }?.coerceAtLeast(1) ?: 1
                    val cell = maxOf(TABLE_MIN_CELL_WIDTH, maxWidth / columns)
                    CompositionLocalProvider(LocalMarkdownDimens provides markdownDimens(tableCellWidth = cell, tableCellPadding = 10.dp)) {
                        MarkdownTable(
                            model.content,
                            model.node,
                            style = model.typography.table,
                            headerBlock = { content, header, width, style ->
                                MarkdownTableHeader(content, header, width, style, verticalAlignment = Alignment.Top, maxLines = Int.MAX_VALUE, overflow = TextOverflow.Clip)
                            },
                            rowBlock = { content, row, width, style ->
                                MarkdownTableRow(content, row, width, style, verticalAlignment = Alignment.Top, maxLines = Int.MAX_VALUE, overflow = TextOverflow.Clip)
                            },
                        )
                    }
                }
            },
        ),
    )
}

private val TABLE_CELL_WIDTH = 116.dp
private val TABLE_MIN_CELL_WIDTH = 84.dp
