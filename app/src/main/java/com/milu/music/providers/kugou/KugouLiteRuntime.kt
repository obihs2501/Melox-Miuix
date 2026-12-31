// SPDX-License-Identifier: AGPL-3.0-or-later
package com.milu.music.providers.kugou

/** Internal bridge so account/settings code in other packages can reach the shared Concept client. */
internal object KugouLiteRuntime {
    val client: KugouLiteClient get() = sharedKugouLite
}
