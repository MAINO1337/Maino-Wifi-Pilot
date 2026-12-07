package za.co.wifipilot.ai

/**
 * A global-setting read-back alone is insufficient: the telephony command
 * must also exit successfully before the operation is marked confirmed.
 * This still does not prove that cellular internet is usable.
 */
internal object MobileDataCommandVerifier {
    fun isConfirmed(
        expectedSetting: String,
        settingsWriteOutput: String,
        serviceCommandOutput: String,
        settingReadback: String
    ): Boolean {
        fun commandSucceeded(output: String): Boolean =
            !output.trimStart().startsWith("exit=") &&
                !output.trimStart().startsWith("ERROR:")
        return settingReadback.trim() == expectedSetting &&
            commandSucceeded(settingsWriteOutput) &&
            commandSucceeded(serviceCommandOutput)
    }
}
