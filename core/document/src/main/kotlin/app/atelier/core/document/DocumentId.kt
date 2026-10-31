package app.atelier.core.document

import java.util.UUID

/** Eindeutige Kennung einer Leinwand; zugleich Name ihres Arbeitsverzeichnisses. */
@JvmInline
value class DocumentId(val value: String) {
    init {
        require(UUID_PATTERN.matches(value)) { "Keine gültige Dokument-ID: $value" }
    }

    override fun toString(): String = value

    companion object {
        private val UUID_PATTERN =
            Regex("[0-9a-f]{8}-[0-9a-f]{4}-[0-9a-f]{4}-[0-9a-f]{4}-[0-9a-f]{12}")

        fun random(): DocumentId = DocumentId(UUID.randomUUID().toString())
    }
}
