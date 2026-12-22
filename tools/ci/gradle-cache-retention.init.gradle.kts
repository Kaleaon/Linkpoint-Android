import org.gradle.api.cache.Cleanup

// Gradle 9.9.4 requires cache retention policies to be configured from an init
// script (beforeSettings) rather than settings.gradle.kts.
// Use Cleanup.DEFAULT without aggressive downloadedResources eviction so
// plugin POMs in modules-2 stay intact for restored configuration caches;
// tools/ci/prune_gradle_build_cache.py enforces the 3-day and size cap on
// build-cache-1 before saving.
beforeSettings {
    caches {
        cleanup.set(Cleanup.DEFAULT)
        buildCache {
            setRemoveUnusedEntriesAfterDays(3)
        }
        createdResources {
            setRemoveUnusedEntriesAfterDays(7)
        }
    }
}
