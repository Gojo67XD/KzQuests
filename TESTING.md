# Manual test checklist
Use a test server with MythicMobs, two accounts (A, B) and a boss with enough health to share.

## Startup
- [ ] Enables with only MythicMobs installed; no stack traces
- [ ] Enables with PlaceholderAPI and LuckPerms
- [ ] Break the YAML: clear error, server keeps running; fix it and `reload` recovers
- [ ] `min-damage-percent: 500`: warning, default used
- [ ] Wrong MySQL password: retries, commands say data is unavailable

## Counting
- [ ] `addboss` with a real name works; a made-up name is rejected
- [ ] `start 100 10m`: announcement and boss bar
- [ ] A does 95%, B 5%: only A gets score; progress rises once
- [ ] Both over 10%: both get the full points
- [ ] Kill by bow, trident and wolf only: owner credited
- [ ] Unlisted mob and `/kill`: unlisted adds nothing; a listed boss adds progress with no contributor
- [ ] Kill inside a MythicDungeons instance (turn `debug` on and check the world name); leave and let it close
- [ ] Two dungeon instances of the same boss both count

## Lifecycle
- [ ] `pause`: timer frozen, kills ignored; `resume` continues
- [ ] Restart mid-quest: progress, ranking, time and hidden bar preference restored
- [ ] Damage a boss, restart, finish it: earlier damage counted (boss must persist)
- [ ] Let the timer run out: failed. `stop`: stopped
- [ ] `reload` twice mid-quest: no duplicate messages or rewards, quest unchanged

## Rewards
- [ ] Milestones pay once each; `percentages: []` pays none
- [ ] `audience: ONLINE` pays a non-contributor
- [ ] Contributor offline at completion: reminder on join, `claim` pays once, second `claim` pays nothing
- [ ] Top 1/2/3 and tie order are correct
- [ ] Unknown reward command: logged, shown in `info`, `reissue` runs only that command after the command exists
- [ ] Kill the server process during a slow reward: not re-paid on restart
- [ ] Set `expiry-days: 0.001` before earning: reward cannot be claimed later

## Display and integration
- [ ] All placeholders with `/papi parse me`
- [ ] With KzBosses (or a stand-in plugin of that name plus a PAPI value set as `boost.placeholder`):
      74 green, 75 and 99 red, 100 purple with black title
- [ ] Without KzBosses: green
- [ ] Permissions: a normal player cannot run admin commands or see them in tab completion
- [ ] A test listener receives `QuestCompleteEvent` exactly once
- [ ] MySQL: repeat a restart and a claim test
- [ ] `/spark` or timings: no database work on the main thread

## 1.1.0
- [ ] Upgrade a copy of your 1.0.0 folder: quest, rewards and bosses intact; backup file created
- [ ] Prefix appears on messages and list headers only, not on list lines or the boss bar
- [ ] Change `prefix` and `reload`; set it to "" and `reload`
- [ ] `bosses` with none, one and several bosses; coloured MythicMobs display names show cleanly
- [ ] `status` while running, paused, completed, failed, stopped (time line only for the first two)
- [ ] Progress bar looks right at 0%, 50% and 100%
- [ ] `addboss` new and existing, `removeboss`, `setprogress`: each confirms what changed
- [ ] `top`, `info` (with and without failed rewards), `claim`, `reissue`, `help` as player and op
