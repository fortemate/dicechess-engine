// SPDX-License-Identifier: AGPL-3.0-only
package dicechess.engine.search

import java.util.Locale

private[search] def normalizeBotId(id: String): String = id.toLowerCase(Locale.ROOT)
