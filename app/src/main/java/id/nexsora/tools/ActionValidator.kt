package id.nexsora.tools

sealed interface ValidationResult {
    data class Valid(
        val action: ToolAction,
        val needsConfirmation: Boolean,
        /** Parameter yang nilainya wajib berasal dari ucapan pengguna (lihat ToolParameter.grounded). */
        val groundedParams: Set<String> = emptySet(),
    ) : ValidationResult
    data class Invalid(val reason: String) : ValidationResult
}

/**
 * Penjaga sebelum eksekusi: tool harus ada, aktif, dan parameternya sesuai schema.
 * Output AI TIDAK PERNAH dieksekusi tanpa melewati validator ini.
 */
class ActionValidator(
    private val registry: ToolRegistry,
    private val isToolEnabled: (String) -> Boolean = { true },
) {
    fun validate(action: ToolAction): ValidationResult {
        val tool = registry.get(action.tool)
            ?: return ValidationResult.Invalid("Tool '${action.tool}' tidak tersedia")
        if (!isToolEnabled(action.tool)) {
            return ValidationResult.Invalid("Tool '${action.tool}' dinonaktifkan di Pengaturan")
        }
        val def = tool.definition
        val known = def.parameters.associateBy { it.name }
        val cleaned = LinkedHashMap<String, String>()

        for (p in def.parameters) {
            val raw = action.parameters[p.name]?.trim()
            if (raw.isNullOrEmpty()) {
                if (p.required) return ValidationResult.Invalid("Parameter '${p.name}' wajib diisi untuk ${def.name}")
                continue
            }
            when (p.type) {
                ParamType.STRING -> {
                    if (raw.length > 500) return ValidationResult.Invalid("Parameter '${p.name}' terlalu panjang")
                    if (p.allowed != null && raw.lowercase() !in p.allowed) {
                        return ValidationResult.Invalid("Nilai '${p.name}' harus salah satu dari ${p.allowed.joinToString()}")
                    }
                    cleaned[p.name] = if (p.allowed != null) raw.lowercase() else raw
                }
                ParamType.INT -> {
                    val v = raw.removeSuffix("%").trim().toDoubleOrNull()?.toInt()
                        ?: return ValidationResult.Invalid("Parameter '${p.name}' harus angka")
                    if (p.min != null && v < p.min) return ValidationResult.Invalid("Parameter '${p.name}' minimal ${p.min}")
                    if (p.max != null && v > p.max) return ValidationResult.Invalid("Parameter '${p.name}' maksimal ${p.max}")
                    cleaned[p.name] = v.toString()
                }
                ParamType.BOOLEAN -> {
                    val b = ToolAction("", mapOf("x" to raw)).bool("x")
                        ?: return ValidationResult.Invalid("Parameter '${p.name}' harus true/false")
                    cleaned[p.name] = b.toString()
                }
            }
        }
        // Parameter tak dikenal dibuang (tidak ikut dieksekusi).
        val unknown = action.parameters.keys - known.keys
        if (unknown.size > 8) return ValidationResult.Invalid("Terlalu banyak parameter tidak dikenal")

        return ValidationResult.Valid(
            ToolAction(def.name, cleaned),
            needsConfirmation = def.risk == ToolRiskLevel.HIGH,
            groundedParams = def.parameters.filter { it.grounded }.map { it.name }.toSet(),
        )
    }
}
