package com.slesdrafts.slengine.ui

/** Phones that stop apps to save power each hide the switch somewhere else; the help only shows the way for this phone. */
internal enum class PhoneFamily(val de: String, val en: String) {
    Samsung(
        "In der App-Info beim Akku „Nicht eingeschränkt“ wählen. Hilft das nicht, im Game Booster den Prioritätsmodus ausschalten.",
        "In the app info, set the battery to “Unrestricted”. If that is not enough, turn off priority mode in Game Booster."
    ),
    Xiaomi(
        "In der App-Info Autostart einschalten, beim Akku keine Beschränkungen wählen und Pop-ups im Hintergrund erlauben. Räumt Game Turbo beim Spielstart auf, Slengine dort als Ausnahme eintragen.",
        "In the app info, turn on autostart, choose no battery restrictions and allow pop-ups in the background. If Game Turbo cleans up when a game starts, add Slengine as an exception there."
    ),
    Oppo(
        "In der App-Info beim Akkuverbrauch Hintergrundaktivität und Autostart erlauben. Hilft das nicht, den Pro-Gamer-Modus ausschalten.",
        "In the app info, allow background activity and auto launch under battery usage. If that is not enough, turn off pro gamer mode."
    ),
    Vivo(
        "In der App-Info beim Akku hohen Verbrauch im Hintergrund erlauben und im iManager den Autostart einschalten.",
        "In the app info, allow high background battery use and turn on autostart in iManager."
    ),
    Huawei(
        "In den Akku-Einstellungen beim App-Start Slengine von Hand verwalten und alle drei Schalter einschalten.",
        "In the battery settings under app launch, manage Slengine manually and turn on all three switches."
    ),
    Other(
        "In der App-Info unter Akku auf „Nicht eingeschränkt“ stellen.",
        "In the app info, set the battery usage to “Unrestricted”."
    );

    companion object {
        fun of(manufacturer: String?, brand: String? = null): PhoneFamily {
            val s = "${manufacturer.orEmpty()} ${brand.orEmpty()}".lowercase()
            fun any(vararg names: String) = names.any { it in s }
            return when {
                any("samsung") -> Samsung
                any("xiaomi", "redmi", "poco") -> Xiaomi
                any("oppo", "realme", "oneplus") -> Oppo
                any("vivo", "iqoo") -> Vivo
                any("huawei", "honor") -> Huawei
                else -> Other
            }
        }
    }
}
