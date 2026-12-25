# Qwen MAF

**Version: beta v0.5.3**

A Windows bridge that drives Chrome tabs on the Qwen Chat web app (https://chat.qwen.ai/) and uses them as a remote LLM agent for your project.

The active transport is the in-house CDP (Chrome DevTools Protocol) client built on java.net.http (WebSocket + HTTP), driving the page through CDP domains including Runtime.evaluate. No Selenium, no Playwright, no browser extensions, no official Qwen API. The transport is CDP-only: no legacy fallback path remains.

## What it does

- Launches two framework-managed Chrome instances: the executor on port 9301 and a lazily started reviewer on port 9302. Each instance runs its own persistent profile from the pool at agent/cache/qwen-profiles/ (runtime data in the target project). Do not close these windows while the pipeline is running.
- Sends prompts into the Qwen composer (textarea.message-input-textarea) and presses the send button (button.send-button).
- Tracks generation through the stop button signal (button.stop-button).
- Extracts code from answers via the per-block Copy control plus the OS clipboard sentinel protocol; polluted and virtualized DOM text is never used as a source.
- Attaches files by replaying a real drag and drop onto the composer (CDP Input.dispatchDragEvent); the chat file picker is not used.
- Handles dual-variant answers: stops the race once the first variant finishes, selects the first-finished variant, waits for collapse, then extracts.
- Short-circuits the response wait on the quota banner; the upgrade button is never clicked.
- Executes the agent answer as a PowerShell script from the project root and renders every USER_MSG marker line as a chat message. The loop repeats until the agent emits AGENT_DONE or AGENT_STOP, or the user presses Stop (Shift+F12).

## Accounts and cooldown

- The framework manages a pool of Chrome profiles keyed by account nickname (div.user-menu-btn-text). Profile folders (profile-NN) are created by the framework; the user never creates them manually.
- Add-account flow: a temporary Chrome instance on port 9303 opens Qwen Chat with a fresh empty profile and waits up to 5 minutes for manual login. Login success is detected by the presence of div.user-content. A newly added account is inserted as the next pool entry and stays there.
- Rotation is sequential. Each account has a budget of 15 + 15 + 15 = 45 generations: 15 generations on Qwen4-Max, 15 on Qwen3.8-Max (switch before generation 16), then 15 on Qwen3.8-Omni-Flash (switch before generation 31) - exactly three model selections per session.
- Warnings are prepended before generations 43, 44 and 45. From the first warning send, regeneration is forbidden.
- When an account reaches generation 45 the framework stores a closure timestamp. The cooldown is exactly 24 hours from that stored timestamp. During the pause the status area shows a countdown, and the add-account button is available only during the pause.
- Clear Accounts (top row) is enabled only at full stop - STOPPED with no start in flight and no pipeline running - and is never hidden. It opens a warning confirmation listing every consequence; Cancel changes nothing. On OK it closes the executor, the reviewer and any plain add-profile Chrome window, kills only framework-owned store-root Chrome processes by PID tree (your own Chrome windows are untouched), deletes every profile-NN folder and pool.json, and resets the generation counters, cooldown timestamps, stored tab ids and resume state. This is irreversible: every account must be logged in again.

## Budgets

All prompt budgets derive from a single source (AgentConstants):

| Parameter | Value |
|---|---|
| Qwen request cap | 131072 chars |
| SAFE_CAP = MAX_TOTAL (send cap) | 120000 chars |
| context.pack.max.chars | 90000 chars |
| ps.output.limit_chars (stdout into the next prompt) | 50000 chars |
| Per-journal ceiling (WIP compaction threshold repurposed) | 50000 chars |
| WIP index ceiling | 10000 chars |
| MEMORY.md ceiling | 30000 chars |
| MEMORY dependent ceiling | 30000 chars |
| Generation timeout | 600000 ms base, plus one streaming-aware extension while generation is in flight (effective ceiling 1200000 ms) |

Over-cap prompts are never silently truncated: the framework composes within budget using explicit truncation markers, or rejects the send with a warning.

## Requirements

- Windows 10 or 11.
- JDK 21 or newer (java on PATH).
- Maven 3.8 or newer (mvn on PATH) for the initial build.
- Google Chrome installed. The framework launches and manages its own Chrome instances; your default Chrome profile is not touched.
- Internet access to https://chat.qwen.ai/.
- One or more Qwen accounts, each logged in once through the built-in add-account flow.

## Install

1. Download the framework zip from the releases page of the repository: https://github.com/a-kuhach/deepthic/releases
2. Extract the contents into an agent/ folder in the root of your project, so the layout is <your-project>/agent/.
3. From your project root run: agent\run.bat
4. On the first run the script checks prerequisites (JDK, Maven), compiles the framework with Maven and starts the GUI. Subsequent runs reuse the build.
5. Click Start in the GUI and enter a task. Add your Qwen accounts through the add-account flow when the pool is empty or during a cooldown pause.

## Configuration

Runtime configuration lives in agent/config.properties (25 keys). Notable behavior:

- The three coupled budget keys (context.pack.max.chars, ps.output.limit_chars, timeout.generation_ms) are normalized to 90000 / 50000 / 600000 on every load; custom values for these three keys are overwritten.
- speed.mode is frozen at INSTANT.
- There is no transport feature-flag key: the transport is CDP-only.

## Agent protocol

The agent replies in exactly one fenced PowerShell block, executed as a script from the project root. All user-facing text travels via single-line USER_MSG marker outputs inside the block. Recognized markers: USER_MSG, AGENT_PAUSE, AGENT_STOP, AGENT_DONE, AGENT_SESSION_MIGRATE_START and AGENT_SESSION_MIGRATE_CONFIRM; the migration markers travel inside the same fenced block. The agent updates its WIP.md index and the current stage journal on every send; file sizes are measured in characters and the send window is 120000 chars. A FORMAT_REMINDER footnote accompanies every prompt, and the full rulebook is delivered only in the first message of a chat.

## Files created at runtime

- agent/config.properties - session state, timeouts, watchdog thresholds, budget keys.
- agent/cache/qwen-profiles/ - the profile pool: pool.json plus one profile-NN folder per account.
- agent/cache/_/ - backups created by the framework and by PS-script mutations.
- agent/app.log - application log.
- agent/history/ - prompts, responses, scripts and execution logs.
- agent/project/WIP.md - the index (one line per journal).
- agent/project/wip/ - per-plan stage journals (NN-slug.md).
- agent/project/MEMORY.md - long-term memory.
- agent/project/memory/ - thematic dependents linked from MEMORY.md.
- agent/project/PLAN.md - the current stage plan (PLANNER edits; other roles read).
- script.ps1 - the last PowerShell script received from the agent (deleted immediately after execution).

## State files and ceilings

The A runtime maintains the following state files under agent/project/ in the target project:

- **WIP.md** (index): one line per journal, ceiling 10000 chars. Never holds process narrative.
- **wip/NN-slug.md** (journals): one per stage plan, ceiling 50000 chars each.
- **MEMORY.md**: long-term memory, ceiling 30000 chars.
- **memory/**: thematic dependents linked from MEMORY.md, ceiling 30000 chars each. Never delivered with the first send.
- **PLAN.md**: current stage plan, edited by PLANNER, read by all other roles.

The send window is 120000 characters. The agent measures file sizes in characters before reading and splits large reads across iterations when necessary.

## UI overview

The window is split into two panes: Chat on the left, PS Console on the right. The bottom bar is organized as four stacked rows: status and controls, attachments, input, and the SEND row. The speed button is hidden. During a cooldown pause the status area shows the countdown and the add-account button.

## License

MIT. See LICENSE.
