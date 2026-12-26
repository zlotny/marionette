package dev.marionette.ui.home

import dev.marionette.ui.copyText
import dev.marionette.R
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.platform.LocalContext
import androidx.compose.material3.Text
import androidx.compose.material3.Surface
import androidx.compose.material3.IconButton
import androidx.compose.material3.Icon
import androidx.compose.material.icons.rounded.ContentCopy
import androidx.compose.material.icons.Icons
import androidx.compose.foundation.text.selection.SelectionContainer
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.geometry.Offset
import com.mikepenz.markdown.compose.elements.MarkdownCodeBlock
import com.mikepenz.markdown.compose.elements.MarkdownCodeFence
import androidx.compose.ui.text.style.TextDirection
import androidx.compose.ui.text.style.TextDecoration
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.TextLinkStyles
import dev.marionette.ui.components.ContentDirection
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.runtime.remember
import androidx.compose.ui.text.SpanStyle
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.withStyle
import androidx.compose.ui.unit.em
import androidx.compose.ui.unit.sp
import com.mikepenz.markdown.model.rememberMarkdownState
import com.mikepenz.markdown.model.markdownAnnotator
import com.mikepenz.markdown.model.markdownPadding
import org.intellij.markdown.MarkdownElementTypes
import org.intellij.markdown.ast.getTextInNode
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
    val codeBackground = MaterialTheme.colorScheme.onSurface.copy(alpha = CODE_BACKGROUND_ALPHA)
    val annotator = remember(codeBackground) { codeSpans(SpanStyle(fontFamily = FontFamily.Monospace, fontSize = INLINE_CODE_SIZE, background = codeBackground)) }
    Markdown(
        rememberMarkdownState(content, retainState = true),
        modifier = modifier,
        typography = markdownTypography(
            h1 = type.headlineSmall.copy(fontWeight = FontWeight.SemiBold),
            h2 = type.titleLarge.copy(fontSize = type.bodyLarge.fontSize * 1.25f, lineHeight = type.bodyLarge.fontSize * 1.75f, fontWeight = FontWeight.SemiBold),
            h3 = type.titleLarge.copy(fontSize = type.bodyLarge.fontSize * 1.06f, lineHeight = type.bodyLarge.fontSize * 1.5f, fontWeight = FontWeight.SemiBold),
            h4 = type.bodyLarge.copy(fontWeight = FontWeight.SemiBold),
            h5 = type.bodyLarge.copy(fontWeight = FontWeight.SemiBold),
            h6 = type.bodyLarge.copy(fontWeight = FontWeight.SemiBold),
            code = type.bodyMedium.copy(fontFamily = FontFamily.Monospace, fontSize = 13.sp, lineHeight = 20.sp),
            inlineCode = type.bodyLarge.copy(fontFamily = FontFamily.Monospace, fontSize = INLINE_CODE_SIZE),
            table = type.bodyMedium,
            textLink = TextLinkStyles(SpanStyle(color = MaterialTheme.colorScheme.primary, fontWeight = FontWeight.Medium, textDecoration = TextDecoration.Underline)),
        ),
        padding = markdownPadding(block = 6.dp, list = 0.dp, listItemTop = 0.dp, listItemBottom = 6.dp, codeBlock = PaddingValues(12.dp)),
        annotator = annotator,
        dimens = markdownDimens(tableCellWidth = TABLE_CELL_WIDTH, tableCellPadding = 10.dp),
        components = markdownComponents(
            codeFence = { MarkdownCodeFence(it.content, it.node, it.typography.code) { code, language, style -> CodeCard(code, language, style) } },
            codeBlock = { MarkdownCodeBlock(it.content, it.node, it.typography.code) { code, language, style -> CodeCard(code, language, style) } },
            checkbox = { MarkdownCheckBox(it.content, it.node, it.typography.text) },
            table = { model ->
                val rule = MaterialTheme.colorScheme.outlineVariant
                val head = MaterialTheme.colorScheme.surfaceContainer
                BoxWithConstraints(Modifier.padding(vertical = 6.dp).clip(TABLE_SHAPE).border(1.dp, rule, TABLE_SHAPE)) {
                    val columns = model.node.children.firstOrNull { it.type == GFMElementTypes.HEADER }?.children?.count { it.type == GFMTokenTypes.CELL }?.coerceAtLeast(1) ?: 1
                    val cell = maxOf(TABLE_MIN_CELL_WIDTH, maxWidth / columns)
                    CompositionLocalProvider(LocalMarkdownDimens provides markdownDimens(tableCellWidth = cell, tableCellPadding = 10.dp)) {
                        MarkdownTable(
                            model.content,
                            model.node,
                            style = model.typography.table,
                            headerBlock = { content, header, width, style ->
                                Box(Modifier.background(head)) { MarkdownTableHeader(content, header, width, style, verticalAlignment = Alignment.Top, maxLines = Int.MAX_VALUE, overflow = TextOverflow.Clip) }
                            },
                            rowBlock = { content, row, width, style ->
                                Box(Modifier.drawBehind { drawLine(rule, Offset.Zero, Offset(size.width, 0f), 1.dp.toPx()) }) { MarkdownTableRow(content, row, width, style, verticalAlignment = Alignment.Top, maxLines = Int.MAX_VALUE, overflow = TextOverflow.Clip) }
                            },
                        )
                    }
                }
            },
        ),
    )
}

@Composable
private fun CodeCard(code: String, language: String?, style: TextStyle) {
    val context = LocalContext.current
    Surface(shape = MaterialTheme.shapes.large, color = MaterialTheme.colorScheme.surfaceContainer, modifier = Modifier.fillMaxWidth().padding(vertical = 6.dp)) {
        Column {
            Row(Modifier.padding(start = 16.dp, end = 4.dp), verticalAlignment = Alignment.CenterVertically) {
                Text(language.orEmpty(), style = MaterialTheme.typography.labelMedium, color = MaterialTheme.colorScheme.onSurfaceVariant, modifier = Modifier.weight(1f))
                IconButton(onClick = { context.copyText(code) }, modifier = Modifier.size(40.dp)) {
                    Icon(Icons.Rounded.ContentCopy, stringResource(R.string.reply_copy), Modifier.size(18.dp), tint = MaterialTheme.colorScheme.onSurfaceVariant)
                }
            }
            SelectionContainer {
                Text(code, style = style.copy(textDirection = TextDirection.Ltr, letterSpacing = 0.sp), softWrap = false, modifier = Modifier.horizontalScroll(rememberScrollState()).padding(start = 16.dp, end = 16.dp, bottom = 14.dp))
            }
        }
    }
}

private val TABLE_SHAPE = RoundedCornerShape(16.dp)
private val INLINE_CODE_SIZE = 0.88.em
private const val CODE_PAD = "\u2009"
private val PAD_STYLE = SpanStyle(fontFamily = FontFamily.SansSerif)

private const val CODE_BACKGROUND_ALPHA = 0.1f

private fun codeSpans(codeStyle: SpanStyle) = markdownAnnotator { content, child ->
    if (child.type != MarkdownElementTypes.CODE_SPAN) return@markdownAnnotator false
    val code = child.getTextInNode(content).toString().trim('`').let { if (it.length > 2 && it.startsWith(' ') && it.endsWith(' ')) it.substring(1, it.length - 1) else it }
    withStyle(codeStyle) {
        withStyle(PAD_STYLE) { append(CODE_PAD) }
        append(code)
        withStyle(PAD_STYLE) { append(CODE_PAD) }
    }
    true
}

private val TABLE_CELL_WIDTH = 116.dp
private val TABLE_MIN_CELL_WIDTH = 84.dp
