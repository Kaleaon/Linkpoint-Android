package app.linkpoint.viewer.ui

import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.res.stringResource
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import app.linkpoint.viewer.ViewerHost
import kotlinx.coroutines.launch
import app.linkpoint.feature.worldtools.R as FeatureWorldToolsR

@Composable
internal fun EstateExperiencesTabContent(
    host: ViewerHost,
    isConnected: Boolean,
    canManageEstate: Boolean,
) {
    val scope = rememberCoroutineScope()
    val regionExperiences by host.session.regionExperiences.collectAsStateWithLifecycle()
    LaunchedEffect(isConnected, regionExperiences.capabilitiesAvailable) {
        if (
            isConnected &&
            regionExperiences.capabilitiesAvailable &&
            !regionExperiences.loaded &&
            !regionExperiences.loading
        ) {
            val _ = host.session.refreshRegionExperiences(force = false)
        }
    }
    LandExperiencesPanel(
        scopeTag = "estate",
        categories = listOf(
            LandExperienceListKind.KEY,
            LandExperienceListKind.ALLOWED,
            LandExperienceListKind.BLOCKED,
        ),
        listsByCategory = mapOf(
            LandExperienceListKind.KEY to regionExperiences.keyIds,
            LandExperienceListKind.ALLOWED to regionExperiences.allowedIds,
            LandExperienceListKind.BLOCKED to regionExperiences.blockedIds,
        ),
        summaries = regionExperiences.summaries,
        isConnected = isConnected,
        capabilitiesAvailable = regionExperiences.capabilitiesAvailable,
        findByNameAvailable = regionExperiences.findByNameAvailable,
        canEdit = canManageEstate,
        loading = regionExperiences.loading,
        error = regionExperiences.error,
        helperTextFor = { category ->
            when (category) {
                LandExperienceListKind.KEY -> stringResource(
                    FeatureWorldToolsR.string.settings_land_experiences_estate_helper_key,
                )

                LandExperienceListKind.ALLOWED -> stringResource(
                    FeatureWorldToolsR.string.settings_land_experiences_estate_helper_allowed,
                )

                LandExperienceListKind.BLOCKED -> stringResource(
                    FeatureWorldToolsR.string.settings_land_experiences_estate_helper_blocked,
                )
            }
        },
        onAddExperience = { category, expId ->
            val nextKey = when (category) {
                LandExperienceListKind.KEY -> regionExperiences.keyIds.filterNot { it == expId } + expId
                else -> regionExperiences.keyIds.filterNot { it == expId }
            }
            val nextAllowed = when (category) {
                LandExperienceListKind.ALLOWED -> regionExperiences.allowedIds.filterNot { it == expId } + expId
                else -> regionExperiences.allowedIds.filterNot { it == expId }
            }
            val nextBlocked = when (category) {
                LandExperienceListKind.BLOCKED -> regionExperiences.blockedIds.filterNot { it == expId } + expId
                else -> regionExperiences.blockedIds.filterNot { it == expId }
            }
            host.session.updateRegionExperiences(
                keyIds = nextKey,
                allowedIds = nextAllowed,
                blockedIds = nextBlocked,
            )
        },
        onRemoveExperience = { category, expId ->
            val nextKey = if (category == LandExperienceListKind.KEY) {
                regionExperiences.keyIds.filterNot { it == expId }
            } else {
                regionExperiences.keyIds
            }
            val nextAllowed = if (category == LandExperienceListKind.ALLOWED) {
                regionExperiences.allowedIds.filterNot { it == expId }
            } else {
                regionExperiences.allowedIds
            }
            val nextBlocked = if (category == LandExperienceListKind.BLOCKED) {
                regionExperiences.blockedIds.filterNot { it == expId }
            } else {
                regionExperiences.blockedIds
            }
            host.session.updateRegionExperiences(
                keyIds = nextKey,
                allowedIds = nextAllowed,
                blockedIds = nextBlocked,
            )
        },
        onRefresh = {
            val _ = scope.launch {
                val _ = host.session.refreshRegionExperiences(force = true)
            }
        },
        onSearchByName = { query ->
            host.session.findExperiencesByName(query)
        },
        worldInput = host.worldInput,
    )
}
