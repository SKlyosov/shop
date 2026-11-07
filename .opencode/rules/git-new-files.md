# New files go to git immediately

- After creating any new file through OpenCode, immediately stage it:
  `git add <path>` (for several new files — one `git add` with all paths).
- After staging, propose a commit to the user: suggest a message following
  Conventional Commits (see AGENTS.md, e.g. `feat: add product exception`).
- NEVER run `git commit` without explicit user confirmation. A proposal is not
  a confirmation — wait for the user to approve the commit (and its message).
- Do not push and do not stage files unrelated to the current task.
