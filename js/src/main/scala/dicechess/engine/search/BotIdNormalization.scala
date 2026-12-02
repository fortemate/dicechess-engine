// SPDX-License-Identifier: AGPL-3.0-only
package dicechess.engine.search

// Scala.js uses locale-independent lowercasing for String.toLowerCase.
private[search] def normalizeBotId(id: String): String = id.toLowerCase
