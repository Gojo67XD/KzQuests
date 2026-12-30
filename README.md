# KzQuests 1.1.0
by Kz1eu

One global "kill bosses before the timer runs out" quest for Paper 1.21.8 (Java 21).

**Requires** MythicMobs 5. **Optional:** PlaceholderAPI, LuckPerms, KzBosses.

## Install
1. Put `KzQuests-1.1.0.jar` in `plugins/` and start the server.
2. Add bosses: `/kzquest addboss <MythicMob internal name> <points>`.
3. Edit the reward commands in `plugins/KzQuests/config.yml`, then `/kzquest reload`.
4. `/kzquest start 500 2h`

Build from source: `./gradlew build` (jar in `build/libs/`). Checks: `./gradlew selfTest`.

## Upgrading from 1.0.0
Stop the server, back up `plugins/KzQuests/`, swap the jar, start. The database is unchanged.
On first start `config.yml` is upgraded: messages you never edited get the new design, edited ones are kept,
and the old file is saved as `config-1.0.0-backup.yml`. Edited messages that are no longer used
(for example `done`, `status`, `claim-result`) are listed in the console.
Kept edited messages do not pick up the new style; delete a line to get the new default.

## Messages
`prefix` in `config.yml` (MiniMessage) starts plugin messages. List lines and the boss bar have none.
The status bar uses `progress-bar-length`, `progress-bar-filled` and `progress-bar-empty`.
The game font is not monospaced, so alignment is by indentation rather than padded columns.

## Commands and permissions
Each command has the node `kzquest.command.<name>`. `kzquest.admin` (op) is the parent of all of them.

| Command | Does | Default |
|---|---|---|
| `/kzquest help` | Commands you can use | everyone |
| `/kzquest bosses` | Bosses that count, highest points first | everyone |
| `/kzquest status` | Progress and time left | everyone |
| `/kzquest top` | Top 10 contributors | everyone |
| `/kzquest claim` | Deliver stored rewards | everyone |
| `/kzquest bar` | Show or hide the boss bar (saved) | everyone |
| `/kzquest start <target> <duration>` | Duration like `90s`, `45m`, `1d2h` | op |
| `/kzquest pause` / `resume` / `stop` | Control the quest. A stopped quest pays nothing further | op |
| `/kzquest reload` | Reload config (quest keeps running) | op |
| `/kzquest addboss <name> <points>` / `removeboss <name>` | Edit the boss list | op |
| `/kzquest setprogress <amount>` | Set progress; can trigger milestones and completion | op |
| `/kzquest debug` | Toggle death/damage logging, show hook status | op |
| `/kzquest info <player>` | Score, rank, unpaid and failed rewards | op |
| `/kzquest reissue <player>` | Re-run failed rewards (player online) | op |

`/kzquest` alone shows the status; an unknown subcommand shows help.

## Placeholders
`%kzquest_progress%` `%kzquest_target%` `%kzquest_percent%` `%kzquest_time_left%` `%kzquest_status%`
`%kzquest_contribution%` `%kzquest_rank%`
`%kzquest_top_1_name%` `%kzquest_top_1_amount%` (also `2` and `3`)

## How it behaves
- A death counts once, only for a listed MythicMob, only while the quest is **running**.
- A player qualifies with at least `min-damage-percent` of max health. Their score rises by the boss's points.
  A boss that dies with nobody qualifying still adds to progress.
- Ties: whoever reached the score first. Two players credited by the same kill are ordered by damage.
- `min-contribution` applies to completion **and** top 3 rewards.
- Online players are paid at once (if `auto-claim-online`). Everyone else uses `/kzquest claim`.
- The timer freezes while paused and, by default, while the server is down.

## Rewards and failures
A reward is marked as claimed in the database **before** its commands run, so it is never paid twice automatically.
- A command that is unknown or throws is logged and kept. Fix it, then `reissue`. Stored commands are the text from
  when the reward was earned: if the command text itself was wrong, correct the `commands` column in the database first.
- Minecraft and most plugins report a command as successful even when it did nothing (bad item name, full inventory,
  unknown player). Those failures **cannot be detected**. Test your reward commands by hand.
- A crash during delivery leaves the reward FAILED / INTERRUPTED. Some of its commands may already have run,
  so check before reissuing.

## Database
SQLite by default. For MySQL set `database.type: mysql` and restart. Use one server per database and prefix.
If the database is down at startup, nothing is counted and it retries every 30 seconds.
If it drops later, writes are queued in memory and retried. Anything still unsaved after 10 seconds at shutdown is lost and logged.

## Limitations
- Damage with no attacker recorded by the server (fire ticks, poison, some environmental effects) is not credited.
- Pets means vanilla tameable pets. Player summons from MythicMobs or other plugins are not credited unless the
  server attributes their damage to the player.
- Boss damage totals are saved on clean shutdown only. After a crash, fights in progress start from zero.
- A mob added with `addboss` in mid-fight only counts damage dealt from then on.

## API
`dev.kz.quests.api.QuestCompleteEvent` fires on the main thread with `getQuestId()` and ranked `getContributors()`
(`playerId`, `score`). It fires once and is not replayed after a restart. KzClans should `softdepend`/`depend` on KzQuests
and listen for it.

## Changelog
### 1.1.0
- Configurable `[KzQuests]` chat prefix.
- New `/kzquest bosses` and `/kzquest help`.
- All messages redesigned and editable, including admin confirmations, errors, debug and config warnings.
- Status shows state, progress, percentage and a progress bar; time left only while running or paused.
- Automatic `config.yml` upgrade with backup. Author set to Kz1eu.
