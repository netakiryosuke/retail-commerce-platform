# Retail commerce platform: development guidance

The project workflow is defined in [WORKING_AGREEMENT.md](WORKING_AGREEMENT.md). Read the applicable instructions and the assigned Issue before work. Use [docs/ROADMAP.md](docs/ROADMAP.md) for delivery dependencies, not as definitive business requirements.

- Work on a separate branch; do not push to main. Keep changes small, preserve the same task context through fixes, and follow the agreed test, Harness, independent review and PR review gates. Do not self-approve or silently bypass a gate.
- PM/PL and PO share a GitHub account for some operations. Begin PM/PL-originated Issue posts with **PM（Dot）** or **PL（Dot）**. The account name alone is not proof of PO approval. Use the assigned Issue for project decisions, and distinguish a genuine PO response from agent commentary. Assign the PO account when actual PO work starts. Leave future Backlog items unassigned until needed; for review or a decision, assign only when requested. For required PO reviews, add a GitHub requested reviewer when the PR author is different from the PO, and mention the PO once in the relevant PR/Issue thread in the dedicated Slack channel. For a PO-authored bootstrap PR, request an explicit confirmation comment instead. Do not mention the PO for routine reviews.
- For tasks planned around discussion from the outset, such as collaborative design, discuss them in ChatGPT and record conclusions and any questions that still need answers in the assigned Issue.
- Write Issue/PR discussions, review feedback and design documents in Japanese, with concise English commit messages and PR titles. Write human-readable test names and test descriptions in Japanese; use a Japanese display name when the language or framework separates display names from code identifiers. Use the existing PR and Issue templates.
- In each PR, estimate how many minutes a human would spend self-reviewing the same diff. Label the estimate 「人間換算の概算」 and keep it separate from measured AI runtime.
- Before committing in any development checkout, set this repository's local Git identity to `Ryosuke Osawa` and `212022772+netakiryosuke@users.noreply.github.com`. Do not rely on a global or inherited email setting. Verify the author and committer on generated commits before pushing; do not change global Git settings or rewrite previously published history without explicit PO authorization.
- Keep the App secret and all other credentials outside code, Issues, PRs, logs and artifacts. Never request that the PO post a credential.
- For independent review, a reviewer separate from implementation reads the assigned Issue, full diff and exact HEAD. Use [independent-application-review](.agents/skills/independent-application-review/SKILL.md) for application code and application-side tooling. Use [independent-infrastructure-review](.agents/skills/independent-infrastructure-review/SKILL.md) for Terraform and infrastructure changes. If both are involved, review both applicable scopes without conflating them. The skills contain general review principles, not private source evidence. Apply the project-specific Harness and business rules independently. Report findings and recommendations only; PM verifies the actual review gates.
- Raise design disagreements and justified improvements as separate suggestions or Issues when outside the current scope.

## Code Review Rules

Apply these rules to changed behavior. Cite the changed line, the affected contract, the consequence and a safe fix. Report ordinary bugs too. Codex findings supplement CI and independent review. Leave mechanical SQL, naming and formatting checks to Harness and linters.

### Preserve effective verification

For build, CI and verification script changes, trace the PR entry point through to the checks that actually run. Flag a required check that loses coverage or can fail while CI passes. For example, a green Maven build can omit layered/DDD rules or embedded SQL checks if the rule sets or goals are no longer bound. A moved step is safe if the same inputs and failures still reach a required gate. An absent OpenAPI directory can legitimately leave its conditional check inactive.

### Keep roles and grouping clear

When writing or reviewing code, name dependencies by role. Prefer `MemberIdentityLinkDao memberIdentityLinkDao` over `MemberIdentityLinkDao dao` when the latter hides which data is handled. Keep related fields together. Treat unclear abbreviations and isolated blank lines that suggest a false grouping as low-priority readability suggestions only. Leave clear local names, `id`, established abbreviations and deliberate group boundaries alone.

When writing or reviewing comments, omit restatements of the code. Explain non-obvious reasons, constraints or intent in Japanese. Preserve English proper names and verbatim external contracts. Treat comment style as a low-priority readability suggestion only.
