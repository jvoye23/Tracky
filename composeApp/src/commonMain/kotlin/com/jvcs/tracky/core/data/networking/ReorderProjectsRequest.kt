package com.jvcs.tracky.core.data.networking

import com.jvcs.tracky.core.data.networking.dto.ProjectSortOrderDto
import kotlinx.serialization.Serializable

/**
 * Body of PUT /api/v1/projects/sort. Carries only the projects whose index actually moved — every
 * project left out keeps the sortIndex the server already has.
 */
@Serializable
data class ReorderProjectsRequest(val updatedAtUtc: String, val items: List<ProjectSortOrderDto>)
