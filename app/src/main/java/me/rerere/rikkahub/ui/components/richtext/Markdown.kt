package me.rerere.rikkahub.ui.components.richtext

import android.content.ClipData
import android.graphics.Canvas
import android.graphics.Paint
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.border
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
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Icon
import androidx.compose.material3.LocalTextStyle
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.RectangleShape
import androidx.compose.ui.graphics.toArgb
import androidx.compose.ui.platform.ClipEntry
import androidx.compose.ui.platform.LocalClipboard
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.SpanStyle
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.tooling.preview.Preview
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.util.fastForEachIndexed
import androidx.core.net.toUri
import kotlinx.coroutines.launch
import kotlinx.datetime.TimeZone
import kotlinx.datetime.toLocalDateTime
import me.rerere.hugeicons.HugeIcons
import me.rerere.hugeicons.stroke.Copy01
import me.rerere.hugeicons.stroke.Download04
import me.rerere.rikkahub.data.datastore.Settings
import me.rerere.rikkahub.data.repository.WorkspaceRepository
import me.rerere.rikkahub.ui.context.LocalSettings
import me.rerere.rikkahub.ui.context.LocalWorkspaceId
import me.rerere.rikkahub.ui.modifier.onClick
import me.rerere.rikkahub.ui.theme.JetbrainsMono
import me.rerere.bettertext.latex.LatexInline
import me.rerere.bettertext.markdown.InlineDecoration
import me.rerere.bettertext.markdown.MarkdownBlock
import me.rerere.bettertext.markdown.MarkdownComponents
import me.rerere.bettertext.markdown.MarkdownInline
import me.rerere.bettertext.markdown.plainText
import me.rerere.bettertext.text.BetterInline
import me.rerere.bettertext.text.ComposableInline
import me.rerere.bettertext.text.DrawnInline
import me.rerere.bettertext.text.InlineAlign
import me.rerere.bettertext.text.InlineMetrics
import org.koin.compose.koinInject
import kotlin.math.roundToInt
import kotlin.time.Clock
import me.rerere.rikkahub.R

@Preview(showBackground = true)
@Composable
private fun MarkdownPreview() {
    MaterialTheme {
        CompositionLocalProvider(LocalSettings provides Settings()) {
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .verticalScroll(rememberScrollState())
                    .padding(16.dp), verticalArrangement = Arrangement.spacedBy(16.dp)
            ) {
                MarkdownBlock(
                    content = "Hi there!", modifier = Modifier.background(Color.Red)
                )
                MarkdownBlock(
                    content = """
                    ### 🌍 This is Markdown Test This Markdown Test
                    1. How many roads must a man walk down
                        * the slings and arrows of outrageous fortune, Or to take arms against a sea of troubles,
                        * by opposing end them.
                            * How many times must a man look up, Before he can see the sky?
                            * How many times $ f(x) = \sum_{n=0}^{\infty} \frac{f^{(n)}(a)}{n!}(x-a)^n$
                    2. How many times must a man look up, Before he can see the sky?

                    * [ ] Before they're allowed to be free? Yes, 'n' how many times can a man turn his head
                    * [x] Before they're allowed to be free? Yes, 'n' how many times can a man turn his head

                    4. For in that sleep of death what dreams may come [citation](1)

                    This is Markdown Test, This <br/> is Markdown Test.
                    ha<br/>ha

                    ***
                    This is Markdown Test, This is Markdown Test.

                    | Name | Age | Address | Email | Job | Homepage |
                    | ---- | --- | ------- | ----- | --- | -------- |
                    | John | 25  | New York | john@example.com | Software Engineer | john.com |
                    | Jane | 26  | London   | jane@example.com | Data Scientist | jane.com |

                    Colors: `#FF5722` `#0f08` `rgb(33, 150, 243)` `rgba(0, 0, 0, 0.5)` `#notacolor`

                    ## HTML Escaping
                    This is a &gt;  test
                """.trimIndent()
                )
            }
        }
    }
}

/**
 * 应用内使用的 Markdown：在通用的 [Markdown] 组件上接入代码高亮、图片预览、LaTeX 渲染、
 * 表格工具栏和搜索引用角标这些和应用相关的能力。
 *
 * @param streaming 内容还在生成时为 true，末尾没写完的语法（如 `**加粗`、`$\frac{`）会被补全或隐藏
 */
@Composable
fun MarkdownBlock(
    content: String,
    modifier: Modifier = Modifier,
    style: TextStyle = LocalTextStyle.current,
    streaming: Boolean = false,
    onClickCitation: (String) -> Unit = {}
) {
    val enableLatexRendering = LocalSettings.current.displaySetting.enableLatexRendering
    val enableQuoteHighlight = LocalSettings.current.displaySetting.enableQuoteHighlight
    val fontSize = LocalTextStyle.current.merge(style).fontSize
    val density = LocalDensity.current
    val quoteColor = MaterialTheme.colorScheme.tertiary
    val defaultTheme = MaterialMarkdownDefaults.theme(style)
    val theme = remember(defaultTheme, fontSize, density, enableQuoteHighlight, quoteColor) {
        defaultTheme.copy(
            inlineCode = defaultTheme.inlineCode.copy(
                fontFamily = JetbrainsMono,
                fontFeatureSettings = "'calt' 0, 'liga' 0, 'clig' 0",
            ),
            // 段落间距跟随字号，调整字体大小时保持比例
            blockSpacing = if (fontSize.isSp) with(density) { fontSize.toDp() } else defaultTheme.blockSpacing,
            quotedText = SpanStyle(color = quoteColor).takeIf { enableQuoteHighlight },
        )
    }

    val currentOnClickCitation by rememberUpdatedState(onClickCitation)
    val components = remember(enableLatexRendering) {
        MarkdownComponents(
            codeBlock = { block ->
                HighlightCodeBlock(
                    code = block.code,
                    language = block.language ?: "plaintext",
                    modifier = Modifier.fillMaxWidth(),
                    completeCodeBlock = block.closed,
                )
            },
            image = { image, _ ->
                ZoomableAsyncImage(
                    model = rememberWorkspaceImageUrl(image.url),
                    contentDescription = image.alt,
                    modifier = Modifier
                        .clip(RoundedCornerShape(8.dp))
                        .widthIn(min = 120.dp)
                        .heightIn(min = 120.dp),
                )
            },
            // 禁用 LaTeX 渲染时不注册公式组件，公式以等宽字体显示源码
            mathBlock = if (enableLatexRendering) {
                { formula -> MathBlock(latex = formula, modifier = Modifier.fillMaxWidth()) }
            } else {
                null
            },
            table = { table -> TableCard(table) },
            details = MaterialMarkdownDefaults.components.details,
            inlineMath = if (enableLatexRendering) {
                { formula -> LatexInline.cached(formula, context) }
            } else {
                null
            },
            inlineLink = { link -> citationWidget(link) { currentOnClickCitation(it) } },
            inlineCodePrefix = { code -> parseColorCode(code)?.let(::ColorSwatch) },
            textDecorations = { text ->
                if ('#' !in text && !text.contains("rgb")) {
                    emptyList()
                } else {
                    TEXT_COLOR.findAll(text).mapNotNull { match ->
                        parseColorCode(match.value)?.let { InlineDecoration(match.range.first, ColorSwatch(it)) }
                    }.toList()
                }
            },
        )
    }

    if (streaming && content.length >= STREAMING_SPLIT_THRESHOLD) {
        val (frozenSegments, activeTail) = remember(content) {
            splitStreamingMarkdownSegments(content)
        }
        if (frozenSegments.isNotEmpty()) {
            Column(
                modifier = modifier.padding(horizontal = 4.dp),
                verticalArrangement = Arrangement.spacedBy(theme.blockSpacing),
            ) {
                frozenSegments.fastForEachIndexed { index, segment ->
                    key(index) {
                        MaterialMarkdown(
                            content = segment,
                            // BetterMarkdown 中非首块标题自带 blockSpacing / 2 额外顶距；分段后补齐该间距确保流式结束合并时 0 像素跳动
                            modifier = if (index > 0 && startsWithAtxHeading(segment)) {
                                Modifier.padding(top = theme.blockSpacing / 2)
                            } else {
                                Modifier
                            },
                            style = style,
                            theme = theme,
                            components = components,
                            streaming = false,
                        )
                    }
                }
                if (activeTail.isNotEmpty()) {
                    key(frozenSegments.size) {
                        MaterialMarkdown(
                            content = activeTail,
                            modifier = if (startsWithAtxHeading(activeTail)) {
                                Modifier.padding(top = theme.blockSpacing / 2)
                            } else {
                                Modifier
                            },
                            style = style,
                            theme = theme,
                            components = components,
                            streaming = true,
                        )
                    }
                }
            }
            return
        }
    }

    MaterialMarkdown(
        content = content,
        modifier = modifier.padding(horizontal = 4.dp),
        style = style,
        theme = theme,
        components = components,
        streaming = streaming,
    )
}

private const val STREAMING_SPLIT_THRESHOLD = 1400
private const val MIN_FROZEN_SEGMENT_CHARS = 1000
private const val MIN_ACTIVE_TAIL_CHARS = 360

/**
 * 长正文流式生成时从左向右单调切分已彻底闭合的顶层章节/段落：
 * - 严格避开未闭合代码块（``` / ~~~）、公式块（$$）、<details> 折叠块，以及列表续项、引用块、表格与引用链接定义；
 * - 切出的前缀段内容恒定不变（由 Compose key 跳过全部解析、排版与 StaticLayout 测量），
 *   仅末尾活跃段随流式增量更新，使数千上万字长文流式输出保持 O(1) 主线程耗时。
 */
internal fun splitStreamingMarkdownSegments(content: String): Pair<List<String>, String> {
    if (content.length < STREAMING_SPLIT_THRESHOLD) return emptyList<String>() to content
    val safeScanEnd = content.length - MIN_ACTIVE_TAIL_CHARS
    if (safeScanEnd < MIN_FROZEN_SEGMENT_CHARS) return emptyList<String>() to content

    val frozen = ArrayList<String>(4)
    var segmentStart = 0
    var openFenceChar = '\u0000'
    var openFenceLen = 0
    var mathEndMarker: String? = null
    var detailsDepth = 0
    var prevLineBlank = false

    var lineStart = 0
    while (lineStart < safeScanEnd) {
        val nl = content.indexOf('\n', lineStart)
        val lineEnd = if (nl < 0) content.length else nl
        val trimmedEnd = if (lineEnd > lineStart && content[lineEnd - 1] == '\r') lineEnd - 1 else lineEnd

        var firstNonSpace = lineStart
        var leadingSpaces = 0
        while (firstNonSpace < trimmedEnd && (content[firstNonSpace] == ' ' || content[firstNonSpace] == '\t')) {
            leadingSpaces += if (content[firstNonSpace] == ' ') 1 else 4
            firstNonSpace++
        }
        val isBlank = firstNonSpace == trimmedEnd

        if (!isBlank &&
            openFenceChar == '\u0000' &&
            mathEndMarker == null &&
            detailsDepth == 0 &&
            prevLineBlank &&
            lineStart - segmentStart >= MIN_FROZEN_SEGMENT_CHARS &&
            leadingSpaces == 0 &&
            isSafeTopLevelBlockStart(content, lineStart, trimmedEnd)
        ) {
            val seg = content.substring(segmentStart, lineStart).trimEnd('\r', '\n')
            if (seg.isNotEmpty()) {
                frozen.add(seg)
                segmentStart = lineStart
            }
        }

        // 更新代码围栏状态
        if (!isBlank && leadingSpaces < 4 && firstNonSpace + 3 <= trimmedEnd) {
            val ch = content[firstNonSpace]
            if (ch == '`' || ch == '~') {
                var run = 0
                while (firstNonSpace + run < trimmedEnd && content[firstNonSpace + run] == ch) run++
                if (run >= 3) {
                    if (openFenceLen == 0) {
                        val infoHasBacktick = ch == '`' &&
                            content.indexOf('`', firstNonSpace + run).let { it in 0 until trimmedEnd }
                        if (!infoHasBacktick) {
                            openFenceChar = ch
                            openFenceLen = run
                        }
                    } else if (ch == openFenceChar && run >= openFenceLen) {
                        var rest = firstNonSpace + run
                        while (rest < trimmedEnd && (content[rest] == ' ' || content[rest] == '\t')) rest++
                        if (rest == trimmedEnd) {
                            openFenceChar = '\u0000'
                            openFenceLen = 0
                        }
                    }
                }
            }
        }

        // 代码围栏外更新公式块（$$ / \[）与 <details> 深度
        if (openFenceLen == 0 && !isBlank) {
            var lastNonWs = trimmedEnd - 1
            while (lastNonWs > firstNonSpace && content[lastNonWs].isWhitespace()) lastNonWs--
            val activeEnd = lastNonWs + 1
            if (mathEndMarker != null) {
                val marker = mathEndMarker
                if (activeEnd - firstNonSpace >= marker.length &&
                    content.regionMatches(activeEnd - marker.length, marker, 0, marker.length)
                ) {
                    mathEndMarker = null
                }
            } else if (activeEnd - firstNonSpace >= 2) {
                if (content[firstNonSpace] == '$' && content[firstNonSpace + 1] == '$') {
                    val closedSameLine = activeEnd - firstNonSpace >= 4 &&
                        content[activeEnd - 1] == '$' &&
                        content[activeEnd - 2] == '$'
                    if (!closedSameLine) mathEndMarker = "$$"
                } else if (content[firstNonSpace] == '\\' && content[firstNonSpace + 1] == '[') {
                    val closedSameLine = activeEnd - firstNonSpace >= 4 &&
                        content[activeEnd - 1] == ']' &&
                        content[activeEnd - 2] == '\\'
                    if (!closedSameLine) mathEndMarker = "\\]"
                }
            }
            if (content.indexOf('<', firstNonSpace).let { it in 0 until trimmedEnd }) {
                val lineSlice = content.substring(firstNonSpace, trimmedEnd)
                if (lineSlice.contains("<details", ignoreCase = true)) detailsDepth++
                if (lineSlice.contains("</details", ignoreCase = true)) {
                    detailsDepth = (detailsDepth - 1).coerceAtLeast(0)
                }
            }
        }

        prevLineBlank = isBlank
        if (nl < 0) break
        lineStart = nl + 1
    }

    if (frozen.isEmpty()) return emptyList<String>() to content
    return frozen to content.substring(segmentStart)
}

private fun isSafeTopLevelBlockStart(text: String, start: Int, end: Int): Boolean {
    if (start >= end) return false
    val ch = text[start]
    if (ch.isWhitespace()) return false
    // 排除引用、表格、HTML 块和链接定义 [ref]:
    if (ch == '>' || ch == '|' || ch == '<' || ch == '[') return false
    // 排除无序列表项（保留分割线 ---/*** 以及 **加粗段首**）
    if (ch == '-' || ch == '+' || ch == '*') {
        if (ch == '*' && start + 2 < end && text[start + 1] == '*' && text[start + 2] != '*' && !text[start + 2].isWhitespace()) {
            return true
        }
        return isHorizontalRuleLine(text, start, end, ch)
    }
    // 排除有序列表项（如 1. 或 1)）
    if (ch in '0'..'9') {
        var i = start
        while (i < end && text[i] in '0'..'9') i++
        if (i < end && (text[i] == '.' || text[i] == ')') && (i + 1 == end || text[i + 1].isWhitespace())) {
            return false
        }
    }
    return true
}

private fun isHorizontalRuleLine(text: String, start: Int, end: Int, marker: Char): Boolean {
    var count = 0
    for (i in start until end) {
        val c = text[i]
        if (c == marker) count++ else if (c != ' ' && c != '\t') return false
    }
    return count >= 3
}

private fun startsWithAtxHeading(text: String): Boolean {
    if (text.isEmpty() || text[0] != '#') return false
    var hashes = 0
    while (hashes < text.length && hashes <= 6 && text[hashes] == '#') hashes++
    return hashes in 1..6 && (hashes == text.length || text[hashes] == ' ' || text[hashes] == '\t' || text[hashes] == '\n')
}

/**
 * 绑定了工作区时, 把 Rootfs 绝对路径 (如 /workspace/out.png) 解析成宿主机上的文件路径;
 * 解析期间返回 null 显示占位图, 找不到文件时原样返回交给 Coil
 *
 * Markdown 解析器会对 src 做百分号编码 (空格、中文等), 需取解码后的 path 并丢掉 query/fragment
 */
@Composable
private fun rememberWorkspaceImageUrl(url: String): String? {
    val workspaceId = LocalWorkspaceId.current
    if (workspaceId == null || !url.startsWith("/") || url.startsWith("//")) return url
    val path = remember(url) { url.toUri().path } ?: return url
    val workspaceRepository: WorkspaceRepository = koinInject()
    val resolved by produceState<String?>(initialValue = null, workspaceId, path) {
        value = workspaceRepository.resolveAbsoluteFile(workspaceId, path)?.absolutePath ?: url
    }
    return resolved
}

// 搜索引用在正文里写作 [citation,域名](引用id)，渲染成可点击的角标
private fun citationWidget(link: MarkdownInline.Link, onClick: (String) -> Unit): BetterInline? {
    val text = link.children.plainText()
    if (!text.startsWith("citation,")) return null
    val domain = text.substringAfter("citation,")
    val id = link.destination
    if (id.length != 6) {
        // id 不合法的引用没法跳转，不显示
        return ComposableInline {}
    }
    return ComposableInline(align = InlineAlign.Center) {
        Box(
            modifier = Modifier
                .clip(CircleShape)
                .clickable { onClick(id.trim()) }
                .background(MaterialTheme.colorScheme.tertiaryContainer)
                .padding(horizontal = 6.dp, vertical = 2.dp),
            contentAlignment = Alignment.Center,
        ) {
            Text(
                text = domain,
                style = TextStyle(
                    fontSize = 10.sp,
                    lineHeight = 10.sp,
                    fontFamily = JetbrainsMono,
                    color = MaterialTheme.colorScheme.onTertiaryContainer,
                    fontWeight = FontWeight.Medium,
                ),
            )
        }
    }
}

// 颜色代码（#RGB、#RRGGBBAA、rgb()/rgba()）前面画一个该颜色的小方块，代码本身仍是可选择的文字
// 尺寸以周围文字字号为单位，描边用文字颜色，色块和背景同色时也能看清
private class ColorSwatch(color: Color) : DrawnInline() {
    private val argb = color.toArgb()

    override fun measure(segment: Int, paint: Paint, metrics: InlineMetrics) {
        val size = SWATCH_SIZE * paint.textSize
        val center = (paint.ascent() + paint.descent()) / 2f
        metrics.width = size + 2 * SWATCH_MARGIN * paint.textSize
        metrics.ascent = size / 2 - center
        metrics.descent = size / 2 + center
    }

    override fun draw(segment: Int, canvas: Canvas, x: Float, baseline: Float, paint: Paint) {
        val em = paint.textSize
        val size = SWATCH_SIZE * em
        val left = x + SWATCH_MARGIN * em
        val top = baseline + (paint.ascent() + paint.descent()) / 2f - size / 2
        val radius = size / 4
        val textColor = paint.color
        paint.style = Paint.Style.FILL
        paint.color = argb
        canvas.drawRoundRect(left, top, left + size, top + size, radius, radius, paint)

        val stroke = maxOf(1f, em / 16f)
        val inset = stroke / 2
        paint.style = Paint.Style.STROKE
        paint.strokeWidth = stroke
        paint.color = textColor and 0x00FFFFFF or (((textColor ushr 24) * 0.3f).toInt() shl 24)
        canvas.drawRoundRect(left + inset, top + inset, left + size - inset, top + size - inset, radius, radius, paint)
    }
}

private const val SWATCH_SIZE = 0.8f
private const val SWATCH_MARGIN = 0.15f

// 正文里只认 6 位和 8 位十六进制，避免把 #123 这类 issue 编号当成颜色；前面是字母数字或 & 时不算（锚点、HTML 实体）
private val TEXT_COLOR = Regex("""(?<![\w&])#(?:[0-9a-fA-F]{8}|[0-9a-fA-F]{6})(?!\w)|rgba?\([^()]*\)""")
private val HEX_COLOR = Regex("#([0-9a-fA-F]{3,4}|[0-9a-fA-F]{6}|[0-9a-fA-F]{8})")
private val RGB_COLOR = Regex("""rgba?\(\s*(\d{1,3})\s*,\s*(\d{1,3})\s*,\s*(\d{1,3})\s*(?:,\s*(\d*\.?\d+)\s*)?\)""")

private fun parseColorCode(code: String): Color? {
    val text = code.trim()
    HEX_COLOR.matchEntire(text)?.let { match ->
        var hex = match.groupValues[1]
        // 简写形式每位重复一次：#F80 -> #FF8800
        if (hex.length <= 4) hex = hex.map { "$it$it" }.joinToString("")
        if (hex.length == 6) hex += "FF"
        // CSS 的透明度在末尾（RRGGBBAA）
        val rgba = hex.toLong(16)
        return Color(
            red = ((rgba shr 24) and 0xFF).toInt(),
            green = ((rgba shr 16) and 0xFF).toInt(),
            blue = ((rgba shr 8) and 0xFF).toInt(),
            alpha = (rgba and 0xFF).toInt(),
        )
    }
    RGB_COLOR.matchEntire(text)?.let { match ->
        val (r, g, b) = match.groupValues.drop(1).take(3).map { it.toInt() }
        if (r > 255 || g > 255 || b > 255) return null
        val alpha = match.groupValues[4].takeIf { it.isNotEmpty() }?.toFloat() ?: 1f
        if (alpha > 1f) return null
        return Color(red = r, green = g, blue = b, alpha = (alpha * 255).roundToInt())
    }
    return null
}

// 表格卡片（工具栏 + 表格）
@Composable
private fun TableCard(table: MarkdownBlock.Table) {
    val clipboardManager = LocalClipboard.current
    val scope = rememberCoroutineScope()
    val context = LocalContext.current
    val latestTable by rememberUpdatedState(table)

    val createDocumentLauncher = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.CreateDocument("text/csv")
    ) { uri ->
        uri?.let {
            val csvBytes = buildTableCsv(latestTable).toByteArray()
            scope.launch {
                try {
                    context.contentResolver.openOutputStream(it)?.use { outputStream ->
                        outputStream.write(csvBytes)
                    }
                } catch (e: Exception) {
                    e.printStackTrace()
                }
            }
        }
    }

    Column(
        modifier = Modifier
            .clip(MaterialTheme.shapes.large)
            .border(BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant), MaterialTheme.shapes.large)
            .background(MaterialTheme.colorScheme.surfaceContainer)
    ) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .background(MaterialTheme.colorScheme.surfaceContainerHighest)
                .padding(horizontal = 12.dp, vertical = 8.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Text(
                text = "表格",
                fontSize = 12.sp,
                lineHeight = 12.sp,
                fontWeight = FontWeight.SemiBold,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
            Spacer(Modifier.weight(1f))
            Row(
                horizontalArrangement = Arrangement.spacedBy(16.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                val iconSize = 16.dp
                val iconTint = MaterialTheme.colorScheme.onSurfaceVariant.copy(alpha = 0.5f)

                Icon(
                    imageVector = HugeIcons.Copy01,
                    contentDescription = stringResource(R.string.copy),
                    tint = iconTint,
                    modifier = Modifier
                        .clip(RoundedCornerShape(4.dp))
                        .onClick {
                            // 仅在点击复制且没有 Markdown 源码时才构建 CSV，避免流式生成表格时每帧重复拼接整张表字符串
                            val current = latestTable
                            val tableText = current.source ?: buildTableCsv(current)
                            scope.launch {
                                clipboardManager.setClipEntry(ClipEntry(ClipData.newPlainText("table", tableText)))
                            }
                        }
                        .padding(4.dp)
                        .size(iconSize)
                )

                Icon(
                    imageVector = HugeIcons.Download04,
                    contentDescription = stringResource(R.string.download),
                    tint = iconTint,
                    modifier = Modifier
                        .clip(RoundedCornerShape(4.dp))
                        .onClick {
                            createDocumentLauncher.launch(
                                "table_${
                                    Clock.System.now().toLocalDateTime(TimeZone.currentSystemDefault())
                                }.csv"
                            )
                        }
                        .padding(4.dp)
                        .size(iconSize)
                )
            }
        }
        MaterialMarkdownDefaults.Table(
            table = table,
            outerBorder = null,
            shape = RectangleShape,
        )
    }
}

// 构建CSV内容，对包含逗号/引号/换行的字段进行转义
private fun buildTableCsv(table: MarkdownBlock.Table): String {
    fun escape(field: String): String {
        return if (field.any { it == ',' || it == '"' || it == '\n' }) {
            "\"${field.replace("\"", "\"\"")}\""
        } else {
            field
        }
    }
    return buildString {
        appendLine(table.header.joinToString(",") { escape(it.content.plainText()) })
        table.rows.forEach { row ->
            appendLine(row.joinToString(",") { escape(it.content.plainText()) })
        }
    }
}
