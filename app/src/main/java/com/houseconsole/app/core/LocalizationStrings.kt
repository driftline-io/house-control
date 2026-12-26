package com.houseconsole.app.core

/**
 * #5 Multi-language UI string table (9 languages: en, fr, es, de, it, pl, ru, zh, ja)
 * with safe automatic fallback to English.
 */
object LocalizationStrings {
    val SUPPORTED_LOCALES = listOf("en", "fr", "es", "de", "it", "pl", "ru", "zh", "ja")

    private val table: Map<String, Map<String, String>> = mapOf(
        "en" to mapOf(
            "home" to "Home",
            "rooms" to "Rooms",
            "lights" to "Lights",
            "climate" to "Climate",
            "energy" to "Energy",
            "cameras" to "Cameras",
            "security" to "Security",
            "media" to "Media",
            "family" to "Family",
            "settings" to "Settings",
            "done" to "Done",
            "cancel" to "Cancel",
            "save" to "Save",
        ),
        "fr" to mapOf(
            "home" to "Accueil", "rooms" to "Pièces", "lights" to "Lumières", "climate" to "Climat",
            "energy" to "Énergie", "cameras" to "Caméras", "security" to "Sécurité", "media" to "Média",
            "family" to "Famille", "settings" to "Réglages", "done" to "Fait", "cancel" to "Annuler", "save" to "Enregistrer",
        ),
        "es" to mapOf(
            "home" to "Inicio", "rooms" to "Habitaciones", "lights" to "Luces", "climate" to "Clima",
            "energy" to "Energía", "cameras" to "Cámaras", "security" to "Seguridad", "media" to "Multimedia",
            "family" to "Familia", "settings" to "Ajustes", "done" to "Hecho", "cancel" to "Cancelar", "save" to "Guardar",
        ),
        "de" to mapOf(
            "home" to "Start", "rooms" to "Räume", "lights" to "Lichter", "climate" to "Klima",
            "energy" to "Energie", "cameras" to "Kameras", "security" to "Sicherheit", "media" to "Wiedergabe",
            "family" to "Familie", "settings" to "Einstellungen", "done" to "Fertig", "cancel" to "Abbrechen", "save" to "Speichern",
        ),
        "it" to mapOf(
            "home" to "Casa", "rooms" to "Stanze", "lights" to "Luci", "climate" to "Clima",
            "energy" to "Energia", "cameras" to "Telecamere", "security" to "Sicurezza", "media" to "Media",
            "family" to "Famiglia", "settings" to "Impostazioni", "done" to "Fatto", "cancel" to "Annulla", "save" to "Salva",
        ),
        "pl" to mapOf(
            "home" to "Dom", "rooms" to "Pokoje", "lights" to "Światła", "climate" to "Klimat",
            "energy" to "Energia", "cameras" to "Kamery", "security" to "Bezpieczeństwo", "media" to "Media",
            "family" to "Rodzina", "settings" to "Ustawienia", "done" to "Gotowe", "cancel" to "Anuluj", "save" to "Zapisz",
        ),
        "ru" to mapOf(
            "home" to "Главная", "rooms" to "Комнаты", "lights" to "Свет", "climate" to "Климат",
            "energy" to "Энергия", "cameras" to "Камеры", "security" to "Охрана", "media" to "Медиа",
            "family" to "Семья", "settings" to "Настройки", "done" to "Готово", "cancel" to "Отмена", "save" to "Сохранить",
        ),
        "zh" to mapOf(
            "home" to "首页", "rooms" to "房间", "lights" to "灯光", "climate" to "空调",
            "energy" to "能源", "cameras" to "监控", "security" to "安防", "media" to "媒体",
            "family" to "家庭", "settings" to "设置", "done" to "完成", "cancel" to "取消", "save" to "保存",
        ),
        "ja" to mapOf(
            "home" to "ホーム", "rooms" to "部屋", "lights" to "照明", "climate" to "空調",
            "energy" to "電力", "cameras" to "カメラ", "security" to "セキュリティ", "media" to "メディア",
            "family" to "家族", "settings" to "設定", "done" to "完了", "cancel" to "キャンセル", "save" to "保存",
        ),
    )

    fun t(key: String, locale: String = "en"): String {
        val lang = locale.trim().lowercase().substringBefore('-').substringBefore('_')
        return table[lang]?.get(key) ?: table["en"]?.get(key) ?: key
    }
}
