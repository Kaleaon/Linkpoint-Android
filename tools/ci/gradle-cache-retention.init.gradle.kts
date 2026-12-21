import org.gradle.api.cache.Cleanup

// Gradle 9.9.4 requires cache retention policies to be configured from an init
// script (beforeSettings) rather than settings.gradle.kts.
beforeSettings {
    caches {
        cleanup.set(Cleanup.ALWAYS)
        buildCache {
            setRemoveUnusedEntriesAfterDays(3)
        }
        createdResources {
            setRemoveUnusedEntriesAfterDays(7)
        }
        downloadedResources {
            setRemoveUnusedEntriesAfterDays(14)
        }
    }
}
