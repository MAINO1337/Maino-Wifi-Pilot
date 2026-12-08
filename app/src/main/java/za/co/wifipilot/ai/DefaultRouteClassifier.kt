package za.co.wifipilot.ai

/**
 * Describes Android's selected default Network transport. This is route
 * telemetry only; it does not prove that the selected network has internet.
 */
internal object DefaultRouteClassifier {
    enum class Route { WIFI, CELLULAR, MULTI_TRANSPORT, OTHER, UNKNOWN }

    fun classify(hasWifi: Boolean?, hasCellular: Boolean?): Route {
        if (hasWifi == null || hasCellular == null) return Route.UNKNOWN
        return when {
            hasWifi && hasCellular -> Route.MULTI_TRANSPORT
            hasCellular -> Route.CELLULAR
            hasWifi -> Route.WIFI
            else -> Route.OTHER
        }
    }
}
