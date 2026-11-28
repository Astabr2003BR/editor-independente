package br.com.mangaverse.editorindependente

/** Ordered edit decision list. It references source URIs; it never owns or modifies source files. */
internal data class TimelineClip(val uri: String, val name: String, val mimeType: String)

internal class ProjectTimeline(initial: List<TimelineClip> = emptyList()) {
    private val clips = initial.toMutableList()
    val items: List<TimelineClip> get() = clips.toList()

    fun add(clip: TimelineClip): Boolean {
        if (clips.any { it.uri == clip.uri }) return false
        clips.add(clip)
        return true
    }

    fun remove(index: Int): TimelineClip? = if (index in clips.indices) clips.removeAt(index) else null

    fun move(index: Int, delta: Int): Boolean {
        val target = index + delta
        if (index !in clips.indices || target !in clips.indices || delta == 0) return false
        val item = clips.removeAt(index)
        clips.add(target, item)
        return true
    }

    fun replace(items: List<TimelineClip>) {
        clips.clear()
        items.forEach { add(it) }
    }
}
