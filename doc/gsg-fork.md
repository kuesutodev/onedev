# GSG OneDev fork: upstream ledger and implementation review

## Reconciliation identity (2026-10-15)

- Branch: `feat/web3-login`.
- Fork before merge: `ff7ef36221d4629e631a6d7d3a88ed964cbc143f`.
- Previous upstream commit / peeled `v14.1.9`:
  `61fbd20725277762a49054b6f54db8f02a1c2d70`.
- Selected latest stable release: **v16.9.1**, published 2026-10-15, discovered through
  <https://api.github.com/repos/theonedev/onedev/releases/latest>.
- Target **commit** / peeled `v16.9.1`: `c39ab0606823bbb3b93bd8e797288b4f12e13b01`.
- Annotated tag object: `2c6f0a36b2a0758d12b15ac0f84e771b5be8c481`. A tag object is not the
  commit hash; use `git rev-parse 'v16.9.1^{commit}'` or `'MERGE_HEAD^{commit}'` to compare commits.
- Integration: `git merge --no-commit --no-ff v16.9.1`. Review state is an **uncommitted merge**.
  The eventual merge commit retains upstream history and all eight original fork commits.

The owner selected preservation of fork features, identities, and configuration, with upstream
migrations/incompatibilities accepted. This is source/package qualification, not production upgrade
acceptance. The separate `archive-backup-restore-plan.md` remains future-work input.

## Customization ledger

Paths below are relative to the repository. Java core paths are under
`server-core/src/main/java/io/onedev/server/`.

| Fork commits | Contract and locations | v16.9.1 disposition |
| --- | --- | --- |
| `9aa24f7dce`, `8a49ccdeec`, `9e5e6982ed` | `server-plugin/server-plugin-sso-evm/`: EIP-191/SIWE EOA signatures, checksummed wallet subject, connector configuration and signing pages | Retained; Jakarta imports and reactor parent migrated. No contract-wallet/EIP-1271 claim. |
| `07b003f2ec` | `server-plugin/server-plugin-sso-solana/`: Ed25519/SIWS, case-sensitive Base58 public keys, signing pages | Retained; Jakarta migration and upstream-managed BouncyCastle version. |
| Wallet commits above | `model/support/administration/sso/`, `service/impl/DefaultSsoAccountService`, `web/page/{security,my/ssoaccounts}`, `web/component/user/ssoaccount` | Preserved provider/subject ownership, explicit linking, and last-admin-wallet safeguard. Adapted upstream logged-in redirect to admit only an explicit matching link request; callback rechecks that identity. Corrected blank redirect handling on that path. |
| `8a49ccdeec`, `18b8132bde`, `166f53cbd5` | `model/User`, `web/component/user/profile`, social SVGs | Preserved `fullName` (Nickname), `twitterHandle`, `discordName`, `githubUsername`, markup and links. No stored-field renaming. |
| `1a11cceb51` and earlier branding | `model/support/administration/BrandingSetting`, logo panel, base/login pages, `server-product/system/site/assets/` | Retained GSG defaults, SVG-first dark/light logos and GSG footer within upstream markup. |
| `9aa24f7dce` product setup | Root/product POMs and `server-product/.../product/Product*Service` | Retained CE profile and single-node implementation; Jakarta/DAO criteria/`ClusterAtomicLong` adaptations. Added required `JobTerminalService` binding. Subscription, audit, AI and terminals remain unavailable/no-op as applicable. |
| `ff7ef36221` | `data/InstanceArchive*`, `data/RepositoryArchiveMode`, `commandhandler/{BackupArchive,RestoreArchive}`, admin backup page | Retained v1 manifest, SHA-256 framing, full/shallow export and same-version restore; migrated filesystem/Git APIs. |
| `ff7ef36221` launcher integration | `server-product/wrapper/distribution/bin/`, wrapper importers, `InstanceArchiveRestoreExecutor` | Added archive commands to new Unix/Windows wrapper distribution/import lists and package checks; restore executor uses Bash. |

No custom feature was deliberately retired. Upstream `server-ee` remains excluded from this product
build. Its Git submodule reference follows upstream; checking it out is not required for `-Pce`.
Do not treat the limited product bindings as equivalent enterprise implementations.

## Review findings

The following are historical limitations retained for a separate change unless marked resolved.
They are source findings, not claims of demonstrated exploits or production recovery.

1. **Remediated — client-controlled wallet deadlines.** `WalletSsoChallenge` now stores server issue/
   expiry time, nonce, domain, exact URI, provider and optional linking user in the session. Every
   callback attempt consumes the challenge; the latest initiation replaces the previous one.
   A missing/extended signed expiry cannot extend the server deadline. Issued-at validation permits
   60 seconds of clock drift. In-flight legacy challenges must restart after upgrade.
2. **High — online archives are not a consistent snapshot and restore has no cross-resource rollback.**
   `InstanceArchiveManager.exportArchive` exports the database before copying mutable project files.
   `restoreArchive` validates before destructive work, but imports the database before replacing site
   directories. A later filesystem failure leaves mixed state. Use maintenance-mode CLI and retain
   independent database/site backups until a full restore rehearsal is accepted.
3. **Remediated — permissive configuration edges.** Both connectors deny enabled empty address
   allowlists and reject invalid entries, including partially invalid lists. Chain restrictions require
   valid values or explicit `*`; malformed configuration fails at save and authentication. Correct
   existing unsafe configurations before enabling wallet-only access; fields retain their stored names.
4. **Remediated — synthetic email reconciliation and unlink revocation.** Wallet connectors and
   reserved `@gsg.local`, `@evm.local`, and `@solana.local` identifiers do not reconcile mailbox ownership.
   A removed wallet link cannot be recreated by matching its retained email. Existing links and
   placeholder values remain intact; relinking requires signing into the owner account explicitly.
   Ordinary non-wallet providers retain upstream verified-email matching.
5. **Remediated — presentation-only password policy.** Wallet flags now reject password authentication
   in the shared realm, before external authentication and also when credentials are cached. This covers
   web login, password-based SSO linking and API/Git HTTP Basic passwords. Access tokens and existing
   sessions retain their separate semantics. Stop the server and run `bin/enable-internal-login.sh`
   (Windows: `.bat`) to clear all wallet password-disable flags and the upstream UI setting, then restart.
6. **Medium — restore job lifecycle is not tracked.** `InstanceArchiveRestoreExecutor.launch` stages
   an archive, starts a process and returns immediately. It does not observe completion, serialize
   concurrent requests, or remove staged input; requests share `logs/restore-archive.log`. Qualify
   process failure, disk exhaustion, upload cross-filesystem moves and concurrent restore explicitly.
7. **Low — Discord profile URLs use usernames as IDs.** `UserProfilePanel` builds
   `https://discord.com/users/<discordName>` although the stored field accepts usernames. That route
   expects a numeric user ID; retain the value and decide whether to display plain text or add an ID.
8. **Resolved migration regression — logged-in wallet linking.** Upstream's new constructor redirect
   bypassed the fork's link flow even though Git merged cleanly. The explicit session link target now
   bypasses that redirect only for the current ordinary account, and the transaction rechecks it.
   Ownership predicate tests do not replace browser/session lifecycle acceptance.
9. **Resolved migration regression — product injector.** A packaged startup failed with missing
   `JobTerminalService`; `ProductJobTerminalService` now rejects terminal operations and permits
   ordinary finished-job cleanup without terminal sessions.
10. **Resolved backup blocker — missing export directory.** The packaged round trip exposed that
    `exportArchive` passed a nonexistent `db` directory to `DataService.exportData`, which expects its
     caller to create it. The archive manager now creates that directory before export.
11. **Upstream-owned, excluded from fork-only remediation — MFA on password-based SSO linking.**
    Upstream `SsoProcessPage.newLinkExistingUserPanel` does not perform the normal TOTP step after
    password validation. The owner requested fixing only fork-owned findings. This upstream flow is
    unchanged except that the fork's wallet-only password policy now blocks password authentication.

Archive extraction safety, expansion limits, full/shallow Git fidelity, browser wallets, reverse-proxy
prefix/CSP behavior and live upgrade recovery still require end-to-end qualification. A checksum only
proves the captured bytes, and shallow archives deliberately omit history.

## Accepted upstream incompatibilities

The authoritative release-specific list is
[`server-product/system/incompatibilities/incompatibilities.md`](../server-product/system/incompatibilities/incompatibilities.md).
Between these versions it includes:

- **15.0:** no Windows containers; `/onedev-build/workspace` / `ONEDEV_WORKSPACE` become
  `/onedev-build/work` / `ONEDEV_WORKDIR`. Review external scripts.
- **15.1:** Kubernetes build volumes use PVCs, and existing workspace user data is removed.
- **16.0:** explicit POSIX/Windows command interpreters replace automatic choice; review heuristic
  migrations. Cross-project issue references and cross-project create-issue actions are restricted.
- **16.1 / 16.1.1:** changed parent/child project linkage and artifact authorization behavior;
  existing LFS locks are removed.
- **16.2.1:** removed PR review/assignment REST resources; migrate callers to PR operations.
- **16.4:** Helm SSH exposure requires `ssh.enabled=true`.
- **16.5:** system GPG signing email/key changes; older system-signed commits show unverified.
- **16.8:** older build logs are no longer displayed.
- **16.8.4:** Buildx image/tools/cache operations require explicit executor security opt-in.
- **16.9:** OneDev Wrapper replaces JSW; supported OS/CPU targets are reduced to Linux/Windows
  amd64/arm64 and Apple Silicon macOS.

## Repeatable commit-level sync

Use the actual upstream remote and selected stable tag. Keep the recorded upstream commit as a ledger
anchor; do not recreate upstream history with copied files or a squashed patch.

```bash
git status --short
git fetch --no-recurse-submodules upstream --tags
git rev-parse 'v16.9.1^{commit}'
git log --oneline 61fbd20725277762a49054b6f54db8f02a1c2d70..HEAD
git merge --no-commit --no-ff v16.9.1
# Reconcile this ledger, inspect clean merges, validate, and stage intended resolutions.
git rev-parse 'MERGE_HEAD^{commit}'
# After an authorized merge commit:
git merge-base --is-ancestor c39ab0606823bbb3b93bd8e797288b4f12e13b01 HEAD
```

The merge command above documents the integration; do not run another merge while this one is pending.
Retain upstream source changes as imported, including generated translations. Fork adjustments should
remain identifiable through `git diff <upstream-commit>` and this ledger. Stage the tested custom
adaptations/new files as well as the auto-staged upstream changes before completing the merge.

## Qualification commands and evidence

Run in this repository with Java 21 (tested), Maven and Git. Wrapper tests also need `zip` and `unzip`.

```bash
mvn -B -Pce -Dmaven.source.skip=true -DreuseForks=false package
bash server-product/wrapper/update.sh test
bash server-product/wrapper/update.sh check-package server-product/target/onedev-16.9.1.zip
```

- **Build hygiene:** an existing product target contained both 14.1.9 and 16.9.1 jars; core generated
  parsers also retained the old ANTLR format. Isolate old build outputs before a major upgrade. Preserve
  `server-product/target/sandbox` first if it contains developer data. Never blindly delete that sandbox.
- **Wrapper tests:** importer, updater, local checkout update, package tamper/mode checks passed after
  providing `zip` via a locally extracted Ubuntu package; no system package install was needed.
- **Reactor:** 517 tests across 148 suites passed with isolated JVMs (`-DreuseForks=false`), followed by
  successful packaging. Default shared-JVM execution exhibited order-dependent class/resource lookup
  and entity-counter failures; representative failures passed in a focused rerun. The underlying
  shared-JVM interference has not been diagnosed, so that mode is not claimed green.
- **Regression scope:** real EVM/Solana signatures and tamper rejection, challenge nonce/domain/expiry
  checks, current-user link ownership, Hibernate profile/wallet/config persistence, archive v1 metadata,
  corrupt segment preflight and cross-version rejection.
- **Packaged smoke:** a disposable extracted installation with loopback HTTP/cluster ports and SSH
  disabled validates runtime wiring and setup HTML; the initial missing terminal binding was fixed.
  Authenticated root-user REST and GSG-branded login HTML returned HTTP 200 before and after a full
  archive export/restore. The stored root identity and an asset changed after backup were recovered;
  the restored server restarted successfully. This small HSQLDB fixture does not qualify populated
  Git/LFS/shallow archives or a production database migration. The test servers were stopped.
- **Final archive fix:** the three archive preflight tests and the reactor package build passed after
  creating the export directory; the packaged full round trip above then passed.
- **Initial upgrade artifact (before wallet remediation):** SHA-256
  `493ffae6feb3f2999fcd202c767bcdaa73840d7712595ece8cd804193dfb53c6`.
  Wrapper package checks passed for that ZIP; the current artifact is recorded below.

Local diagnostic logs are under `/tmp/opencode/onedev-*`. Old product output was preserved at
`/tmp/opencode/onedev-product-target-before-clean-20261015`, including its pre-existing sandbox;
old core output at `/tmp/opencode/onedev-core-target-before-clean-20261015`.
These local paths are diagnostic artifacts, not release provenance.

Validation logs: `onedev-16.9.1-validation-isolated-jvms.log`, `onedev-archive-fix-validation.log`,
`onedev-wrapper-test-complete.log` under `/tmp/opencode/`; successful round-trip logs/HTML/API evidence
are under `/tmp/opencode/onedev-roundtrip-d_iy91ko/`. The GSG skill catalog passes 168 tests, lint and
type checks (`/tmp/opencode/onedev-skills-final.log`).

### Fork-owned wallet security qualification (2026-10-15)

The owner scoped remediation to fork-owned review findings (challenge binding, wallet-email ownership,
password-policy enforcement, and fail-open configuration), excluding the inherited upstream MFA flow.
Stored connector fields, provider/subject keys, user profiles and placeholder values are preserved.

- Full final reactor: **530 tests across 153 suites**, zero failures/errors, followed by packaging:
  `/tmp/opencode/onedev-wallet-security-full-final.log`.
- New regressions exercise actual signed EVM/Solana callbacks; provider/URI/age/replay rejection;
  server deadlines and concurrent claims; enabled empty/malformed lists and service/API save rejection;
  deleted-link email matching, explicit relinking and ordinary-provider compatibility; and the real
  password realm with both cached and uncached credentials and recovery.
- Source/test/POM fingerprints: `/tmp/opencode/onedev-wallet-security-source.json`.
- Current `server-product/target/onedev-16.9.1.zip` SHA-256:
  `0164867659bd80c591a9bb1f30b00a87b5dff79142429535cedeca0ae61aa708`.
- Wrapper package/classpath/permissions check passed:
  `/tmp/opencode/onedev-wallet-security-package-check.log`.
- Updated OneDev skill and checklist: 168 catalog tests, lint and types passed; installed copies
  synchronized. Evidence: `/tmp/opencode/onedev-wallet-security-skills-2.log`.
- Packaged qualification passed on a fresh loopback installation: normal password authentication,
  API rejection of an enabled empty whitelist, denial of new Basic password requests under wallet-only
  policy, continued access-token authentication, and offline recovery/restart clearing both EVM/Solana
  flags while preserving legacy restrictive allowlists. Logs and package digest:
  `/tmp/opencode/onedev-wallet-security-4y99g7dv/`; summary:
  `/tmp/opencode/onedev-wallet-security-smoke-3.log`. All test servers were stopped and bulky disposable
  installations removed. Real browser-wallet extensions and production migration remain separate gates.
- Earlier fixture attempts are retained in the task plan: an incomplete provider fixture (exact cause
  unconfirmed; added persisted readback checks), and an overly specific assertion against deliberately
  generic HTTP authentication errors. Core fixture/dependency fixes, the skill context-budget failure,
  and timed-out/superseded full runs also retain their logs under `/tmp/opencode/onedev-wallet-security-*`.

## Deployment rehearsal contract

1. Retain the pre-upgrade fork binary, database backup, complete site storage and external configuration.
   Confirm free disk for source data, export staging, compressed archive and restore staging together.
2. Restore a **14.1.9 archive using the matching 14.1.9 fork** first. Then rehearse the upstream upgrade
   procedure against that copied installation. The v1 archive validator intentionally rejects a known
   version mismatch; do not bypass it or copy old JDBC jars into a newer running install.
3. Follow <https://docs.onedev.io/upgrade-guide/bare-metal> (or the actual deployment's container/chart
   guide) using the custom built product. Review every accepted incompatibility against deployed usage.
4. Check existing users, provider/subject links, connector settings, social fields, admin recovery,
   login/link/unlink, logos, Git clone/push, CI jobs, APIs, agents and permissions against pre-upgrade data.
5. Export and restore full and shallow **same-version** archives in disposable targets. Compare DB
   identities, Git refs/history expectations, LFS, attachments, assets and driver files. Inject import
   and copy failures; a success log alone is not recovery evidence.
6. Rollback restores the old binary **and** its matching database/site snapshot. Starting the old binary
   on an already migrated database is not the rollback procedure.

The companion GSG skill is `packages/tools/skills/src/onedev-dev/` in the sibling GSG repository.
