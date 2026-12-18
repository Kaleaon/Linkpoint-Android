import app.linkpoint.core.mock.MockGrid

/**
 * Runs the fake grid used by the tests so the Android app (or any viewer) can log in to it.
 *
 *   ./gradlew :mockgrid:run --args="10.0.2.2"              # emulator host bridge (12 regions by default)
 *   ./gradlew :mockgrid:run --args="10.0.2.2 --regions=16" # customize deterministic region count
 *
 * Login URL: http://<host>:9000/login   Any avatar name and password are accepted.
 */
internal const val DEFAULT_CLI_REGION_COUNT: Int = 12

internal fun resolveAdvertisedHost(args: Array<String>): String = args
    .firstOrNull { !it.startsWith("--") && it.isNotBlank() }
    ?.trim()
    ?: "127.0.0.1"

internal fun resolveRegionCount(args: Array<String>): Int {
    val flag = args.firstOrNull { it.startsWith("--regions=") } ?: return DEFAULT_CLI_REGION_COUNT
    return flag.substringAfter("--regions=").trim().toIntOrNull()?.coerceAtLeast(1) ?: DEFAULT_CLI_REGION_COUNT
}

internal fun createMockGrid(
    host: String,
    httpPort: Int = 9000,
    simPort: Int = 9001,
    regionCount: Int = DEFAULT_CLI_REGION_COUNT,
): MockGrid = MockGrid(
    httpPort = httpPort,
    simPort = simPort,
    advertisedHost = host,
    regionCount = regionCount,
)

fun main(args: Array<String>) {
    val host = resolveAdvertisedHost(args)
    val regionCount = resolveRegionCount(args)
    createMockGrid(host = host, regionCount = regionCount).start().use { grid ->
        println("Mock grid running.")
        println("  login URL : ${grid.loginUrl}")
        println("  regions   : ${grid.regions.size} (${grid.regions.joinToString { it.name }})")
        println("  press Ctrl-C to stop")
        Thread.currentThread().join()
    }
}
