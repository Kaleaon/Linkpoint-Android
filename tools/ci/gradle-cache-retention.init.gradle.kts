// Gradle 9.9.4 cache retention policy.
// Gradle 9 restricts Settings.caches entryRetention mutations to init scripts
// (installed into ~/.gradle/init.d/ or passed via --init-script).
beforeSettings {
    caches {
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
