package ai.grokbuild.phone.ui

import androidx.compose.foundation.background
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.text.selection.DisableSelection
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.layout.Layout
import androidx.compose.ui.unit.Constraints
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.LinkAnnotation
import androidx.compose.ui.text.SpanStyle
import androidx.compose.ui.text.TextLinkStyles
import androidx.compose.ui.text.buildAnnotatedString
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextDecoration
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.text.withLink
import androidx.compose.ui.text.withStyle
import androidx.compose.ui.unit.TextUnit
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import ai.grokbuild.phone.net.ChatTextLink
import ai.grokbuild.phone.net.MdBlock
import ai.grokbuild.phone.net.codeBlockCopyText
import ai.grokbuild.phone.net.MdSpan
import ai.grokbuild.phone.net.chatTextLinks
import ai.grokbuild.phone.net.parseInlines
import ai.grokbuild.phone.net.parseMarkdownBlocks
import ai.grokbuild.phone.net.resolveProjectFile
import ai.grokbuild.phone.net.tableColumnWidth
import ai.grokbuild.phone.net.visibleWebLink
import ai.grokbuild.phone.net.webUrl

@Composable
fun MarkdownView(
    text: String,
    modifier: Modifier = Modifier,
    projectRoot: String = "",
    onOpenFile: ((String) -> Unit)? = null,
    onOpenUrl: ((String) -> Unit)? = null,
) {
    val blocks = remember(text) {
        runCatching { parseMarkdownBlocks(text) }.getOrDefault(emptyList())
    }
    if (blocks.isEmpty()) {
        Text(text, color = TextPri, fontSize = 15.sp, modifier = modifier)
        return
    }
    Column(modifier) {
        blocks.forEach { block ->
            when (block) {
                is MdBlock.Heading -> {
                    val size = when (block.level) {
                        1 -> 22.sp
                        2 -> 18.sp
                        3 -> 16.sp
                        else -> 15.sp
                    }
                    InlineMarkdown(
                        block.text,
                        modifier = Modifier.padding(top = 8.dp, bottom = 4.dp),
                        fontWeight = FontWeight.SemiBold,
                        fontSize = size,
                        projectRoot = projectRoot,
                        onOpenFile = onOpenFile,
                        onOpenUrl = onOpenUrl,
                    )
                }
                is MdBlock.Paragraph -> {
                    InlineMarkdown(
                        block.text,
                        modifier = Modifier.padding(vertical = 3.dp),
                        projectRoot = projectRoot,
                        onOpenFile = onOpenFile,
                        onOpenUrl = onOpenUrl,
                    )
                }
                is MdBlock.Quote -> {
                    Row(
                        Modifier
                            .fillMaxWidth()
                            .padding(vertical = 4.dp)
                            .background(Surface, RoundedCornerShape(8.dp))
                            .padding(start = 10.dp, top = 6.dp, end = 8.dp, bottom = 6.dp),
                    ) {
                        InlineMarkdown(
                            block.text,
                            color = TextSec,
                            projectRoot = projectRoot,
                            onOpenFile = onOpenFile,
                            onOpenUrl = onOpenUrl,
                        )
                    }
                }
                is MdBlock.Code -> {
                    val copyText = codeBlockCopyText(block)
                    val body = block.text.ifBlank { " " }
                    Column(
                        Modifier
                            .fillMaxWidth()
                            .padding(vertical = 4.dp)
                            .background(Surface, RoundedCornerShape(8.dp))
                            .padding(horizontal = 10.dp, vertical = 6.dp),
                    ) {
                        if (copyText != null) {
                            Row(
                                Modifier.fillMaxWidth(),
                                horizontalArrangement = Arrangement.End,
                                verticalAlignment = Alignment.CenterVertically,
                            ) {
                                if (block.lang.isNotBlank()) {
                                    Text(
                                        block.lang,
                                        color = TextSec,
                                        fontSize = 11.sp,
                                        fontFamily = FontFamily.Monospace,
                                        maxLines = 1,
                                        overflow = TextOverflow.Ellipsis,
                                        modifier = Modifier.weight(1f),
                                    )
                                }
                                DisableSelection {
                                    CopyBlockButton(copyText)
                                }
                            }
                        }
                        Text(
                            text = buildAnnotatedString {
                                appendFileAware(
                                    body,
                                    SpanStyle(color = TextPri, fontFamily = FontFamily.Monospace),
                                    projectRoot,
                                    onOpenFile,
                                    onOpenUrl,
                                )
                            },
                            fontSize = 12.sp,
                            fontFamily = FontFamily.Monospace,
                        )
                    }
                }
                is MdBlock.ListBlock -> {
                    Column(Modifier.fillMaxWidth().padding(vertical = 4.dp)) {
                        block.items.forEachIndexed { idx, item ->
                            Row(Modifier.fillMaxWidth().padding(bottom = 2.dp)) {
                                Text(
                                    if (block.ordered) "${idx + 1}. " else "• ",
                                    color = Accent,
                                    fontSize = 15.sp,
                                )
                                InlineMarkdown(
                                    item,
                                    modifier = Modifier.fillMaxWidth(),
                                    projectRoot = projectRoot,
                                    onOpenFile = onOpenFile,
                                    onOpenUrl = onOpenUrl,
                                )
                            }
                        }
                    }
                }
                is MdBlock.Table -> MarkdownTable(
                    block,
                    projectRoot = projectRoot,
                    onOpenFile = onOpenFile,
                    onOpenUrl = onOpenUrl,
                )
                MdBlock.Rule -> {
                    Spacer(
                        Modifier
                            .fillMaxWidth()
                            .padding(vertical = 8.dp)
                            .height(1.dp)
                            .background(AccentDim),
                    )
                }
            }
        }
    }
}

@Composable
private fun MarkdownTable(
    block: MdBlock.Table,
    projectRoot: String,
    onOpenFile: ((String) -> Unit)?,
    onOpenUrl: ((String) -> Unit)?,
) {
    val scroll = rememberScrollState()
    MarkdownTableGrid(
        block,
        projectRoot = projectRoot,
        onOpenFile = onOpenFile,
        onOpenUrl = onOpenUrl,
        modifier = Modifier
            .padding(vertical = 6.dp)
            .horizontalScroll(scroll)
            .background(Surface, RoundedCornerShape(8.dp)),
    )
}

@Composable
private fun MarkdownTableGrid(
    block: MdBlock.Table,
    projectRoot: String,
    onOpenFile: ((String) -> Unit)?,
    onOpenUrl: ((String) -> Unit)?,
    modifier: Modifier = Modifier,
) {
    val cols = maxOf(block.headers.size, block.rows.maxOfOrNull { it.size } ?: 0)
    if (cols == 0) return
    val grid = buildList {
        add(List(cols) { block.headers.getOrElse(it) { "" } })
        block.rows.forEach { row -> add(List(cols) { row.getOrElse(it) { "" } }) }
    }
    Layout(
        modifier = modifier,
        content = {
            grid.forEachIndexed { rowIndex, row ->
                val header = rowIndex == 0
                row.forEach { cell ->
                    InlineMarkdown(
                        cell.ifEmpty { "\u00a0" },
                        color = if (header) Accent else TextPri,
                        fontWeight = if (header) FontWeight.SemiBold else FontWeight.Normal,
                        fontSize = 12.sp,
                        modifier = Modifier.padding(horizontal = 8.dp, vertical = 6.dp),
                        projectRoot = projectRoot,
                        onOpenFile = onOpenFile,
                        onOpenUrl = onOpenUrl,
                    )
                }
            }
            Box(
                Modifier
                    .fillMaxWidth()
                    .height(1.dp)
                    .background(AccentDim),
            )
        },
    ) { measurables, _ ->
        val cells = measurables.dropLast(1)
        val rule = measurables.last()
        val linePx = 1.dp.roundToPx().coerceAtLeast(1)
        val samples = Array(cols) { ArrayList<Int>() }
        cells.forEachIndexed { index, measurable ->
            samples[index % cols] += measurable.maxIntrinsicWidth(Constraints.Infinity)
        }
        val widths = IntArray(cols) { column ->
            val measured = samples[column]
            val header = measured.firstOrNull() ?: 0
            val body = if (measured.size <= 1) emptyList() else measured.drop(1)
            tableColumnWidth(header, body).coerceAtLeast(1)
        }
        val placed = cells.mapIndexed { index, measurable ->
            val width = widths[index % cols]
            measurable.measure(Constraints(minWidth = width, maxWidth = width))
        }
        val rowHeights = IntArray(grid.size)
        placed.forEachIndexed { index, placeable ->
            val row = index / cols
            if (placeable.height > rowHeights[row]) rowHeights[row] = placeable.height
        }
        val tableWidth = widths.sum()
        val tableHeight = rowHeights.sum() + linePx
        val rulePlaceable = rule.measure(
            Constraints(
                minWidth = tableWidth,
                maxWidth = tableWidth,
                minHeight = linePx,
                maxHeight = linePx,
            ),
        )
        layout(tableWidth, tableHeight) {
            var y = 0
            for (row in grid.indices) {
                var x = 0
                for (column in 0 until cols) {
                    placed[row * cols + column].place(x, y)
                    x += widths[column]
                }
                y += rowHeights[row]
                if (row == 0) {
                    rulePlaceable.place(0, y)
                    y += linePx
                }
            }
        }
    }
}

@Composable
private fun InlineMarkdown(
    text: String,
    modifier: Modifier = Modifier,
    fontWeight: FontWeight = FontWeight.Normal,
    fontSize: TextUnit = TextUnit.Unspecified,
    color: Color = TextPri,
    projectRoot: String = "",
    onOpenFile: ((String) -> Unit)? = null,
    onOpenUrl: ((String) -> Unit)? = null,
) {
    val size = if (fontSize == TextUnit.Unspecified) 15.sp else fontSize
    val spans = remember(text) { runCatching { parseInlines(text) }.getOrDefault(listOf(MdSpan.Text(text))) }
    val annotated = buildAnnotatedString {
        if (spans.isEmpty()) append(text)
        spans.forEach { span ->
            when (span) {
                is MdSpan.Text -> appendFileAware(
                    span.text,
                    SpanStyle(color = color, fontWeight = fontWeight),
                    projectRoot,
                    onOpenFile,
                    onOpenUrl,
                )
                is MdSpan.Bold -> appendFileAware(
                    span.text,
                    SpanStyle(color = color, fontWeight = FontWeight.Bold),
                    projectRoot,
                    onOpenFile,
                    onOpenUrl,
                )
                is MdSpan.Italic -> appendFileAware(
                    span.text,
                    SpanStyle(color = color, fontStyle = FontStyle.Italic),
                    projectRoot,
                    onOpenFile,
                    onOpenUrl,
                )
                is MdSpan.Code -> appendFileAware(
                    span.text,
                    SpanStyle(
                        color = Accent,
                        fontFamily = FontFamily.Monospace,
                        background = Surface,
                    ),
                    projectRoot,
                    onOpenFile,
                    onOpenUrl,
                )
                is MdSpan.Link -> appendMarkdownLink(
                    span,
                    SpanStyle(color = Accent, fontWeight = FontWeight.Medium),
                    projectRoot,
                    onOpenFile,
                    onOpenUrl,
                )
            }
        }
    }
    Text(text = annotated, fontSize = size, modifier = modifier)
}

private fun AnnotatedString.Builder.appendMarkdownLink(
    span: MdSpan.Link,
    style: SpanStyle,
    projectRoot: String,
    onOpenFile: ((String) -> Unit)?,
    onOpenUrl: ((String) -> Unit)?,
) {
    val page = webUrl(span.url)
    if (page != null && onOpenUrl != null) {
        appendClickable(visibleWebLink(span.label, page), page, style, onOpenUrl)
        return
    }
    val file = if (onOpenFile != null && projectRoot.isNotBlank()) {
        resolveProjectFile(span.url, projectRoot) ?: resolveProjectFile(span.label, projectRoot)
    } else {
        null
    }
    if (file != null && onOpenFile != null) {
        appendClickable(span.label.ifBlank { span.url }, file, style, onOpenFile)
        return
    }
    appendFileAware(
        "${span.label} (${span.url})",
        style,
        projectRoot,
        onOpenFile,
        onOpenUrl,
    )
}

private fun AnnotatedString.Builder.appendFileAware(
    text: String,
    style: SpanStyle,
    projectRoot: String,
    onOpenFile: ((String) -> Unit)?,
    onOpenUrl: ((String) -> Unit)?,
) {
    val links = chatTextLinks(text, projectRoot).filter { link ->
        when (link) {
            is ChatTextLink.File -> onOpenFile != null
            is ChatTextLink.Web -> onOpenUrl != null
        }
    }
    if (links.isEmpty()) {
        withStyle(style) { append(text) }
        return
    }
    var cursor = 0
    for (link in links) {
        if (link.start < cursor || link.endExclusive > text.length) continue
        if (link.start > cursor) {
            withStyle(style) { append(text.substring(cursor, link.start)) }
        }
        val shown = text.substring(link.start, link.endExclusive)
        when (link) {
            is ChatTextLink.File -> if (onOpenFile != null) {
                appendClickable(shown, link.absolutePath, style, onOpenFile)
            }
            is ChatTextLink.Web -> if (onOpenUrl != null) {
                appendClickable(shown, link.url, style, onOpenUrl)
            }
        }
        cursor = link.endExclusive
    }
    if (cursor < text.length) {
        withStyle(style) { append(text.substring(cursor)) }
    }
}

private fun AnnotatedString.Builder.appendClickable(
    shown: String,
    target: String,
    style: SpanStyle,
    onClick: (String) -> Unit,
) {
    withLink(
        LinkAnnotation.Clickable(
            tag = target,
            styles = TextLinkStyles(
                style = style.copy(color = Accent, textDecoration = TextDecoration.Underline),
            ),
            linkInteractionListener = { onClick(target) },
        ),
    ) {
        append(shown)
    }
}
