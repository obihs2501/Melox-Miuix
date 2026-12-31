// SPDX-License-Identifier: AGPL-3.0-or-later
package com.milu.music.providers.kugou

/** Shared process-wide Kugou Concept client (device identity, dfid and auth caches). */
internal object KugouLiteRuntime {
    val client: KugouLiteClient by lazy { KugouLiteClient() }
}
