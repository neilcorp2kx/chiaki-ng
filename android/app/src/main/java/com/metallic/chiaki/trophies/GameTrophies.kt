// SPDX-License-Identifier: LicenseRef-AGPL-3.0-only-OpenSSL

package com.metallic.chiaki.trophies

/** A game the account played on any console. titleId is the release, such as PPSA01234_00. */
data class RecentGame(val titleId: String, val name: String)
{
	companion object
	{
		/** Lines of CoreNative.recentGames() after the first */
		fun parse(lines: List<String>): List<RecentGame> = lines.mapNotNull { line ->
			val fields = line.split('\t')
			if(fields.size < 2 || fields[0].isEmpty()) null else RecentGame(fields[0], fields[1])
		}
	}
}

data class Trophy(
	val id: Int,
	val grade: Grade,
	val earned: Boolean,
	val earnedAtMs: Long?,
	/** The game keeps the name and description secret until it is earned */
	val hidden: Boolean,
	/** For a trophy that counts something */
	val count: Long?,
	val target: Long?,
	/** Percent of the players who have it */
	val earnedByPercent: Double?,
	val name: String,
	val detail: String)
{
	enum class Grade { BRONZE, SILVER, GOLD, PLATINUM }

	/** How far it is, 0 to 1, or null if it counts nothing */
	val progress: Float? get() = if(count == null || target == null || target <= 0) null else (count.toDouble() / target).coerceIn(0.0, 1.0).toFloat()

	val isSecret get() = hidden && !earned
}

/** The trophies of one game, with what the account has earned */
data class GameTrophies(val name: String, val earned: Int, val total: Int, val trophies: List<Trophy>)
{
	class Sections(
		/** Counting trophies that are more than halfway, the nearest first */
		val near: List<Trophy>,
		/** The other ones to earn, those most players have first */
		val open: List<Trophy>,
		/** The latest first */
		val earned: List<Trophy>)

	fun sections(): Sections
	{
		val (earned, left) = trophies.partition { it.earned }
		val near = left.filter { !it.isSecret && (it.progress ?: 0f) >= NEAR }.sortedByDescending { it.progress }.take(MOST_NEAR)
		return Sections(near,
			(left - near.toSet()).sortedByDescending { it.earnedByPercent ?: -1.0 },
			earned.sortedByDescending { it.earnedAtMs ?: 0L })
	}

	companion object
	{
		private const val NEAR = 0.5f
		private const val MOST_NEAR = 3

		/** Lines of CoreNative.trophies() after the first, or null if they are not that */
		fun parse(lines: List<String>): GameTrophies?
		{
			val head = lines.firstOrNull()?.split('\t') ?: return null
			if(head.size < 3)
				return null
			return GameTrophies(head[0], head[1].toIntOrNull() ?: return null, head[2].toIntOrNull() ?: return null,
				lines.drop(1).mapNotNull { trophy(it.split('\t')) })
		}

		private fun trophy(fields: List<String>): Trophy?
		{
			if(fields.size < 10)
				return null
			return Trophy(
				id = fields[0].toIntOrNull() ?: return null,
				grade = Trophy.Grade.values().firstOrNull { it.name.equals(fields[1], ignoreCase = true) } ?: Trophy.Grade.BRONZE,
				earned = fields[2] == "earned",
				earnedAtMs = fields[3].toLongOrNull(),
				hidden = fields[4] == "hidden",
				count = fields[5].toLongOrNull(),
				target = fields[6].toLongOrNull(),
				earnedByPercent = fields[7].toDoubleOrNull(),
				name = fields[8],
				detail = fields[9])
		}
	}
}
