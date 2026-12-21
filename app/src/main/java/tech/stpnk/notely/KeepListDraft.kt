package tech.stpnk.notely

class KeepListDraft(items: List<KeepItem>) {
    val items = items.toMutableList()
    private val existingIds = items.map { it.id }.toSet()

    fun update(id: String, text: String? = null, checked: Boolean? = null) {
        val index = items.indexOfFirst { it.id == id }
        val item = items[index]
        items[index] = item.copy(text = text ?: item.text, checked = checked ?: item.checked)
    }

    fun setChecked(id: String, checked: Boolean) {
        val index = items.indexOfFirst { it.id == id }
        for (i in index until endOfBranch(index)) items[i] = items[i].copy(checked = checked)
        if (!checked) {
            var parentId = items[index].parentItemId
            while (parentId.isNotBlank()) {
                val parent = items.indexOfFirst { it.id == parentId }
                if (parent < 0) break
                items[parent] = items[parent].copy(checked = false)
                parentId = items[parent].parentItemId
            }
        }
    }

    fun add(toEnd: Boolean = true): KeepItem = newItem("", 0, "").also { items.add(if (toEnd) items.size else 0, it) }

    fun completedRows(): List<Pair<KeepItem, Boolean>> {
        val result = mutableListOf<Pair<KeepItem, Boolean>>()
        val byId = items.associateBy { it.id }
        val seen = mutableSetOf<String>()
        fun add(item: KeepItem) {
            if (!seen.add(item.id)) return
            byId[item.parentItemId]?.let { add(it) }
            result.add(item to !item.checked)
        }
        items.filter { it.checked }.forEach { add(it) }
        return result
    }

    fun split(id: String, value: String): List<KeepItem> {
        val index = items.indexOfFirst { it.id == id }
        val item = items[index]
        val parts = value.replace("\r\n", "\n").replace('\r', '\n').split('\n')
        update(id, text = parts.first())
        val added = parts.drop(1).map { newItem(it, item.depth, item.parentItemId) }
        items.addAll(endOfBranch(index), added)
        return added
    }

    fun move(id: String, targetId: String, after: Boolean, requestedDepth: Int? = null): Boolean {
        val moved = previewMove(id, targetId, after, requestedDepth) ?: return false
        if (moved == items) return false
        items.clear(); items.addAll(moved)
        return true
    }

    fun previewMove(id: String, targetId: String, after: Boolean, requestedDepth: Int? = null): List<KeepItem>? {
        val from = items.indexOfFirst { it.id == id }
        val to = items.indexOfFirst { it.id == targetId }
        if (from < 0 || to < 0) return null
        val end = endOfBranch(from)
        if (to in from + 1 until end) return null
        val branch = items.subList(from, end).toList()
        val target = items[to]
        var depth = (requestedDepth ?: target.depth).coerceIn(0, 1)
        if (branch.any { it.depth - branch.first().depth + depth > 1 }) return null
        val remaining = items.toMutableList()
        remaining.subList(from, end).clear()
        var insertion: Int
        if (id == targetId) {
            insertion = from
            if (depth == 0 && target.parentItemId.isNotBlank()) {
                val parentIndex = remaining.indexOfFirst { it.id == target.parentItemId }
                if (parentIndex >= 0) insertion = endOfBranch(parentIndex, remaining)
            }
        } else {
            var targetIndex = remaining.indexOfFirst { it.id == targetId }
            if (depth == 0 && target.depth > 0) {
                while (remaining[targetIndex].parentItemId.isNotBlank()) {
                    val parent = remaining.indexOfFirst { it.id == remaining[targetIndex].parentItemId }
                    if (parent < 0) break
                    targetIndex = parent
                }
            }
            insertion = if (after) endOfBranch(targetIndex, remaining) else targetIndex
        }
        val parent = if (depth > 0) remaining.take(insertion).lastOrNull { it.depth == 0 } else null
        if (parent == null) depth = 0
        val delta = depth - branch.first().depth
        remaining.addAll(insertion, branch.mapIndexed { index, item ->
            item.copy(depth = item.depth + delta, parentItemId = if (index == 0) parent?.id.orEmpty() else item.parentItemId)
        })
        return remaining
    }

    fun forSave(): List<KeepItem> = items.filter { it.id in existingIds || it.text.isNotBlank() || items.any { child -> child.parentItemId == it.id } }

    private fun endOfBranch(index: Int, source: List<KeepItem> = items): Int {
        var end = index + 1
        while (end < source.size && source[end].depth > source[index].depth) end++
        return end
    }

    private fun newItem(text: String, depth: Int, parent: String) = KeepItem(text, false, depth,
        KeepClient.newId(), parent)
}
