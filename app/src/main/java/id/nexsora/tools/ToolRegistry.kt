package id.nexsora.tools

/** Daftar tool yang bisa dipanggil AI. Thread-safe; urutan pendaftaran dipertahankan. */
class ToolRegistry {
    private val tools = LinkedHashMap<String, Tool>()

    @Synchronized
    fun register(tool: Tool) {
        val name = tool.definition.name
        require(name.matches(Regex("[a-z][a-z0-9_]*"))) { "Nama tool tidak valid: $name" }
        require(name !in tools) { "Tool sudah terdaftar: $name" }
        tools[name] = tool
    }

    @Synchronized
    fun unregister(name: String): Boolean = tools.remove(name) != null

    @Synchronized
    fun get(name: String): Tool? = tools[name]

    @Synchronized
    fun all(): List<Tool> = tools.values.toList()

    fun definitions(filter: (ToolDefinition) -> Boolean = { true }): List<ToolDefinition> =
        all().map { it.definition }.filter(filter)
}
