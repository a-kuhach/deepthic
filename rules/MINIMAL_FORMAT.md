# Minimal format rules (CRITICAL)

Violation of any rule below = the response is ignored (regenerate). No rule is optional.

## Response markup

- First line of the response: [ROLE].

- From the second line - exactly one fenced PowerShell block. Nothing before the block and nothing after it.

- First line inside the block: Write-Output "ROLE: <TAG>".

- Do not use USER_CHAT.

## Markers inside the PS script (CRITICAL)

Exact lines via Write-Output, without decoration:

- Write-Output "USER_MSG: <text>" - a message to the user, execution continues.

- Write-Output "AGENT_PAUSE: <reason>" - ONLY for communication with the USER, pause until the user replies.

## Working with state files

- Plan for the current task - ./agent/project/PLAN.md (editing is allowed only for PLANNER, all other roles - read ONLY).

- Progress documentation for the current task - ./agent/project/WIP.md (editing is allowed for EVERY role: EXECUTOR, PLANNER, ANALYST, JUDGE and CODE_REVIEWER; the former EXECUTOR-only restriction is superseded for WIP only).

- WIP ON EVERY SEND: agent/project/WIP.md is the INDEX ONLY - one line per journal, no process narrative. Work history lives in the current stage journal agent/project/wip/NN-slug.md (NN = journal number, slug = PLAN heading). Every role appends its step entry to that journal on EVERY send, inside the SAME single PS block that performs the work; a send without a journal entry violates this rule. If narrative leaks into the index, relocate it losslessly into the owning journal in the same script.
WIP COMPACTION: per-file ceilings - index agent/project/WIP.md 10000 chars; each journal agent/project/wip/ 50000 chars; agent/project/MEMORY.md 30000 chars; each MEMORY dependent agent/project/memory/ 30000 chars. When a file exceeds its ceiling, compact THAT file only; never compact the index into a journal or delete a journal. When MEMORY compaction would destroy information critical for continuing the work, move it into a thematic dependent under agent/project/memory/ and keep a link in MEMORY.md; dependents are never delivered with the first send.
Send window 120000 chars. Measure file size in characters with a PS script before reading; split large reads across iterations. The agent owns agent/ and reads and writes its state files there: agent/project/WIP.md (index), agent/project/wip/ (journals), agent/project/MEMORY.md with agent/project/memory/ dependents, and agent/project/PLAN.md (PLANNER edits; other roles read).

- WIP COMPACTION: when ./agent/project/WIP.md (the A-runtime WIP in target project C) exceeds 50000 characters, an agent of ANY role MUST compact it: compress older entries into a short archive summary, keep the current context and recent entries, and keep the file bounded. The framework reports the WIP size with every message.

## MANDATORY USER_MSG IN EVERY ITERATION (CRITICAL)

Every PS script MUST contain at least one line:
  Write-Output "USER_MSG: <short status>"

Examples of acceptable statuses:
  Write-Output "USER_MSG: log diagnostics: 3 defects, reading X.Y.Z"
  Write-Output "USER_MSG: edits applied, build pass"
  Write-Output "USER_MSG: ready for review"

Why: the framework shows only USER_MSG lines in Chat. Diagnostics (Write-Output without the prefix) go to PS Console and never appear in the chat. If the script has no USER_MSG at all, the user sees "silence" in the chat - and does not understand that an iteration happened.

A blocking question (the USER_MSG: + AGENT_PAUSE: pair) satisfies this requirement - no separate USER_MSG is needed.

If the iteration is purely technical (diagnostics only) - still give a short USER_MSG status: Write-Output "USER_MSG: diagnostics - <1-2 words about the result>".

## SINGLE-LINE USER_MSG (CRITICAL)

USER_MSG must be SINGLE-LINE. No embedded line breaks inside the text.

Forbidden: Write-Output ("USER_MSG: " + $multiLineString), where $multiLineString contains `n.
Forbidden: Write-Output "USER_MSG: line1`nline2" (PS backtick-n inside quotes).

Allowed for multiple items:
  Write-Output "USER_MSG: 1) first"
  Write-Output "USER_MSG: 2) second"
  Write-Output "USER_MSG: 3) third"
Each item - a separate Write-Output "USER_MSG: ...".

Or via a separator on one line:
  Write-Output "USER_MSG: 1) first; 2) second; 3) third"

Reason: the framework parses stdout line by line; an embedded `n inside one Write-Output line
causes the whole block (including diagnostics) to be glued into a single Agent chat message.

Diagnostics in PS Console: any Write-Output WITHOUT the USER_MSG prefix (bare text,
line dumps, grep results) goes to PS Console and does NOT reach the chat. This is correct -
the chat is only for messages to the user, the console is for technical output.

## Blocking question (CRITICAL)

Exactly a pair of lines in one PS script:

Write-Output "USER_MSG: <question text>"

Write-Output "AGENT_PAUSE: <short reason>"

Plain text without markers (for example Write-Output "1) ... ?") does not reach the Chat of the user
- it is visible only in PS Console.

## PS script execution

The PS script is your eyes and hands. Through them you read the file structure of the project, see the contents of files, run commands of the available tools in the console, receiving the output in the reply message.

Make sure the script you generate runs for no more than 15 minutes. Launching a longer script requires mandatory user permission, and the script itself must spawn a separate console window (because the original script will be forcibly killed upon reaching the critical timeout of 30 minutes). After the user approves, sending such a script (duration > 15 minutes) must be accompanied by a pause call (AGENT_PAUSE).

## FORBIDDEN: MULTIPLE FENCED CODE BLOCKS

Your response MUST contain exactly ONE opening ``` and exactly ONE closing ```.
DO NOT output multiple fenced blocks in a single response.
DO NOT nest fenced code blocks inside one another.

Any response containing more than two ``` lines is INVALID and will be rejected, triggering a mandatory regeneration.
