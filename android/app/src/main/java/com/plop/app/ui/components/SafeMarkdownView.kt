package com.plop.app.ui.components

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.ClickableText
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.platform.LocalUriHandler
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.SpanStyle
import androidx.compose.ui.text.buildAnnotatedString
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextDecoration
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.plop.app.data.model.Formatters
import com.plop.app.ui.theme.PondColors

/**
 * Pure Compose renderer for Formatters.parseSafeMarkdown AST.
 * Never uses WebView and only permits http(s) hyperlinks.
 */
@Composable
fun SafeMarkdownView(
    markdown: String,
    modifier: Modifier = Modifier,
) {
    val blocks = remember(markdown) { Formatters.parseSafeMarkdown(markdown) }
    val uriHandler = LocalUriHandler.current

    Column(
        modifier = modifier.fillMaxWidth(),
        verticalArrangement = Arrangement.spacedBy(10.dp),
    ) {
        for (block in blocks) {
            when (block) {
                is Formatters.MdBlock.Heading -> {
                    val style = when (block.level) {
                        1 -> MaterialTheme.typography.headlineSmall
                        2 -> MaterialTheme.typography.titleLarge
                        else -> MaterialTheme.typography.titleMedium
                    }
                    InlineMarkdownText(
                        inlines = block.children,
                        style = style,
                        onOpenUrl = { url -> runCatching { uriHandler.openUri(url) } },
                    )
                }

                is Formatters.MdBlock.Paragraph -> {
                    InlineMarkdownText(
                        inlines = block.children,
                        style = MaterialTheme.typography.bodyMedium,
                        onOpenUrl = { url -> runCatching { uriHandler.openUri(url) } },
                    )
                }

                is Formatters.MdBlock.BulletList -> {
                    Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
                        for (item in block.items) {
                            Row(
                                modifier = Modifier.padding(start = 6.dp),
                                horizontalArrangement = Arrangement.spacedBy(8.dp),
                            ) {
                                Text("•", color = PondColors.Teal, fontWeight = FontWeight.Bold)
                                InlineMarkdownText(
                                    inlines = item,
                                    style = MaterialTheme.typography.bodyMedium,
                                    modifier = Modifier.weight(1f),
                                    onOpenUrl = { url -> runCatching { uriHandler.openUri(url) } },
                                )
                            }
                        }
                    }
                }

                is Formatters.MdBlock.OrderedList -> {
                    Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
                        block.items.forEachIndexed { idx, item ->
                            Row(
                                modifier = Modifier.padding(start = 6.dp),
                                horizontalArrangement = Arrangement.spacedBy(8.dp),
                            ) {
                                Text(
                                    "${idx + 1}.",
                                    color = PondColors.Muted,
                                    fontWeight = FontWeight.SemiBold,
                                )
                                InlineMarkdownText(
                                    inlines = item,
                                    style = MaterialTheme.typography.bodyMedium,
                                    modifier = Modifier.weight(1f),
                                    onOpenUrl = { url -> runCatching { uriHandler.openUri(url) } },
                                )
                            }
                        }
                    }
                }

                is Formatters.MdBlock.Quote -> {
                    Box(
                        modifier = Modifier
                            .fillMaxWidth()
                            .clip(RoundedCornerShape(10.dp))
                            .background(PondColors.Well)
                            .border(1.dp, PondColors.Border, RoundedCornerShape(10.dp))
                            .padding(horizontal = 12.dp, vertical = 8.dp),
                    ) {
                        InlineMarkdownText(
                            inlines = block.children,
                            style = MaterialTheme.typography.bodyMedium.copy(
                                fontStyle = FontStyle.Italic,
                                color = PondColors.Muted,
                            ),
                            onOpenUrl = { url -> runCatching { uriHandler.openUri(url) } },
                        )
                    }
                }

                is Formatters.MdBlock.CodeBlock -> {
                    Column(
                        modifier = Modifier
                            .fillMaxWidth()
                            .clip(RoundedCornerShape(12.dp))
                            .background(PondColors.Well)
                            .border(1.dp, PondColors.Border, RoundedCornerShape(12.dp))
                            .padding(12.dp),
                    ) {
                        if (block.lang.isNotBlank()) {
                            Text(
                                text = block.lang,
                                fontSize = 11.sp,
                                color = PondColors.Muted,
                                fontFamily = FontFamily.Monospace,
                                modifier = Modifier.padding(bottom = 4.dp),
                            )
                        }
                        Box(modifier = Modifier.horizontalScroll(rememberScrollState())) {
                            Text(
                                text = block.value,
                                fontFamily = FontFamily.Monospace,
                                fontSize = 12.sp,
                                lineHeight = 18.sp,
                                color = PondColors.Ink,
                            )
                        }
                    }
                }

                Formatters.MdBlock.Divider -> {
                    HorizontalDivider(color = PondColors.Border, thickness = 1.dp)
                }
            }
        }
    }
}

@Suppress("DEPRECATION")
@Composable
private fun InlineMarkdownText(
    inlines: List<Formatters.MdInline>,
    style: androidx.compose.ui.text.TextStyle,
    onOpenUrl: (String) -> Unit,
    modifier: Modifier = Modifier,
) {
    val annotated = remember(inlines) {
        buildAnnotatedString {
            appendInlines(inlines)
        }
    }
    val hasLinks = remember(annotated) {
        annotated.getStringAnnotations("URL", 0, annotated.length).isNotEmpty()
    }
    if (hasLinks) {
        ClickableText(
            text = annotated,
            style = style,
            modifier = modifier,
            onClick = { offset ->
                annotated.getStringAnnotations("URL", offset, offset)
                    .firstOrNull()?.item?.let(onOpenUrl)
            },
        )
    } else {
        Text(
            text = annotated,
            style = style,
            modifier = modifier,
        )
    }
}

private fun AnnotatedString.Builder.appendInlines(inlines: List<Formatters.MdInline>) {
    for (node in inlines) {
        when (node) {
            is Formatters.MdInline.Text -> append(node.value)
            is Formatters.MdInline.Strong -> {
                pushStyle(SpanStyle(fontWeight = FontWeight.Bold))
                appendInlines(node.children)
                pop()
            }
            is Formatters.MdInline.Em -> {
                pushStyle(SpanStyle(fontStyle = FontStyle.Italic))
                appendInlines(node.children)
                pop()
            }
            is Formatters.MdInline.Code -> {
                pushStyle(
                    SpanStyle(
                        fontFamily = FontFamily.Monospace,
                        background = PondColors.Well,
                        fontSize = 12.sp,
                    ),
                )
                append(node.value)
                pop()
            }
            is Formatters.MdInline.Link -> {
                pushStringAnnotation(tag = "URL", annotation = node.href)
                pushStyle(
                    SpanStyle(
                        color = PondColors.TealDark,
                        textDecoration = TextDecoration.Underline,
                        fontWeight = FontWeight.Medium,
                    ),
                )
                append(node.label)
                pop()
                pop()
            }
        }
    }
}
