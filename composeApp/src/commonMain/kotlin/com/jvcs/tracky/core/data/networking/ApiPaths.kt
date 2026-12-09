package com.jvcs.tracky.core.data.networking

/**
 * The versioned prefix every backend route and the realtime socket live under.
 *
 * The backend moved everything from `/api` to `/api/v1` and does not redirect the old paths
 * (tracky-shared-specs/docs/backend-v1-*.md), so a route written without this prefix simply 404s.
 */
internal const val API_PREFIX = "/api/v1"
