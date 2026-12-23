package org.caojun.kuaishoucheckin.capture

import android.util.Xml
import java.io.StringReader
import org.caojun.kuaishoucheckin.logic.Bounds
import org.xmlpull.v1.XmlPullParser

data class UiNode(
    val text: String?,
    val contentDesc: String?,
    val packageName: String?,
    val bounds: Bounds?,
    val clickable: Boolean,
    val children: MutableList<UiNode> = mutableListOf()
)

object UiTreeParser {

    private val BOUNDS = Regex("""\[(-?\d+),(-?\d+)\]\[(-?\d+),(-?\d+)\]""")

    fun parse(xml: String): UiNode? = runCatching { parseInternal(xml) }.getOrNull()

    private fun parseInternal(xml: String): UiNode? {
        val parser = Xml.newPullParser()
        parser.setInput(StringReader(xml))
        var event = parser.eventType
        var root: UiNode? = null
        val stack = ArrayDeque<UiNode>()

        while (event != XmlPullParser.END_DOCUMENT) {
            when (event) {
                XmlPullParser.START_TAG -> if (parser.name == "node") {
                    val node = UiNode(
                        text = parser.getAttributeValue(null, "text"),
                        contentDesc = parser.getAttributeValue(null, "content-desc"),
                        packageName = parser.getAttributeValue(null, "package"),
                        bounds = parseBounds(parser.getAttributeValue(null, "bounds")),
                        clickable = parser.getAttributeValue(null, "clickable") == "true"
                    )
                    if (stack.isEmpty()) {
                        root = node
                    } else {
                        stack.last().children.add(node)
                    }
                    stack.addLast(node)
                }

                XmlPullParser.END_TAG -> if (parser.name == "node" && stack.isNotEmpty()) {
                    stack.removeLast()
                }
            }
            event = parser.next()
        }
        return root
    }

    private fun parseBounds(value: String?): Bounds? {
        val match = BOUNDS.matchEntire(value ?: return null) ?: return null
        val v = match.groupValues
        return Bounds(
            left = v[1].toIntOrNull() ?: return null,
            top = v[2].toIntOrNull() ?: return null,
            right = v[3].toIntOrNull() ?: return null,
            bottom = v[4].toIntOrNull() ?: return null
        )
    }
}
