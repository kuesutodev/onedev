# GSG OneDev fork: upstream ledger and implementation review

## Reconciliation identity (2026-12-25)

- Branch: `main` (fast-forwarded from `feat/web3-login`).
- Fork before merge: `e49314b2965cf1a0aece3080eae1c593731f4319` (previously anchored on `v16.9.1` / `db2e7e9ffe`).
- Previous upstream commit / peeled `v16.9.1`:
  `c39ab0606823bbb3b93bd8e797288b4f12e13b01`.
- Selected latest stable release: **v17.2.13** (matching `upstream/main`).
- Target **commit** / peeled `v17.2.13`: `63a129e6d42d9a8b704b0ef91b955848622bfbc0`.
- Annotated tag object: `a7d821dde91890921e2e9a1eb54cc44feb23d2dd`. A tag object is not the
  commit hash; use `git rev-parse 'v17.2.13^{commit}'` or `'MERGE_HEAD^{commit}'` to compare commits.
- Merge commit: `976f1b40a25365e8854807857e289dc0c83f8b2b` (`chore(onedev): merge upstream v17.2.13`),
  followed by 10 Pass-1 atomic security remediation commits (`599578b78f` through `8659dc192b`),
  ledger checkpoint `a6ed166260`, 4 Pass-2 atomic security remediation commits
  (`5f9d5c9215`, `3e4e18a248`, `c1baaf6d0d`, `48b62be4cd`), ledger checkpoint `cc4fd0b9b5`,
  and 8 Pass-3 defense-in-depth, wallet-compatibility, and UX polish commits (`212928a23c` through
  `e58661c2d7`).
  `git merge-base --is-ancestor 63a129e6d42d9a8b704b0ef91b955848622bfbc0 HEAD` exits `0`.

The owner selected preservation of fork features, identities, and configuration, with upstream
migrations/incompatibilities accepted. This is source/package qualification, not production upgrade
acceptance. The separate `archive-backup-restore-plan.md` remains future-work input.

## Customization ledger

Paths below are relative to the repository. Java core paths are under
`server-core/src/main/java/io/onedev/server/`.

| Fork commits | Contract and locations | v17.2.13 disposition |
| --- | --- | --- |
| `9aa24f7dce`, `8a49ccdeec`, `9e5e6982ed`, `4482a133de`, `92b140f105`, `54daf27204`, `bf5adb8835`, `c1baaf6d0d`, `b5973822a1`, `41bf27754e`, `cf312d0a93` | `server-plugin/server-plugin-sso-evm/`: EIP-191/SIWE EOA signatures, checksummed wallet subject, connector configuration and signing pages | Retained; parent version aligned to `17.2.13`. Inlined signing helpers, raw wire-byte canonical ECDSA verification, session-bound challenge/statement checks, `no-store`/anti-framing/CSP headers, path-safe `0x1234_5678` default login handle + `0x1234...5678` nickname, Wicket cancel link, deduplicated styles, and unified login notice (`HideLinkUserBehavior` retired). No contract-wallet/EIP-1271 claim. |
| `07b003f2ec`, `4482a133de`, `54daf27204`, `bf5adb8835`, `c1baaf6d0d`, `3551cbf9d7`, `b5973822a1`, `41bf27754e`, `cf312d0a93` | `server-plugin/server-plugin-sso-solana/`: Ed25519/SIWS, case-sensitive Base58 public keys, signing pages | Retained; parent version aligned to `17.2.13` and upstream-managed BouncyCastle version. Inlined Base58 helper, Solflare/Wallet-Standard provider & signature support, session-bound challenge/statement checks, `no-store`/anti-framing/CSP headers, path-safe default login handle + short-address nickname, Wicket cancel link, deduplicated styles, and unified login notice (`HideLinkUserBehavior` retired). |
| Wallet commits above, `db2e7e9ffe`, `a7b46e9125`, `bf5adb8835`, `8659dc192b`, `3e4e18a248`, `c1baaf6d0d`, `f60a528e60`, `b5973822a1`, `aa3aed3088`, `cf312d0a93`, `e58661c2d7` | `model/support/administration/sso/`, `service/impl/{DefaultSsoAccountService,DefaultSsoProviderService,DefaultUserService,DefaultMembershipService,DefaultGroupService}`, `web/page/{security,my/ssoaccounts,admin/ssosetting}`, `web/component/user/ssoaccount` | Retained provider/subject ownership, explicit linking, challenge session binding, password policy (covering `SignUpPage`, `PasswordResetPage`, `DefaultRememberMeManager`, and server-side `LoginPage` form hiding), SSO button icons, collision-free username suggestion, friendly provider-delete feedback, and admin-wallet lockout safeguard across SSO account/provider and user/group/membership mutations. Adapted `SsoProcessPage` for upstream 2FA linking while omitting `linkExistingUserTab` server-side for wallet connectors or disabled password login. |
| `8a49ccdeec`, `18b8132bde`, `166f53cbd5`, `8659dc192b` | `model/User`, `web/component/user/profile`, social SVGs | Retained `fullName` (Nickname), `twitterHandle`, `discordName`, `githubUsername`, `@Pattern` handle validation, numeric-ID-only Discord links, markup and links. System display name uses upstream `OemUtils.getProductName()`. |
| `1a11cceb51` and earlier branding, `e58661c2d7` | `server-product/system/oem/oem.properties`, `web/component/brandlogo/BrandLogoPanel`, `web/page/base/BasePage`, `web/page/security/LoginPage.html`, `server-product/system/site/assets/` | Adapted default product name `"GSG"` to upstream's new `OemService` (`oem/oem.properties` in `server-product/system/`) so `BrandingSetting` and `BrandingSettingPage` remain upstream-clean (`ProductDisplayNameTest` compatible). Retained GSG login footer, restored SSO provider button icons, and adapted SVG-first dark/light logos and favicons (`siteIcon` + new `darkSiteIcon`) with `BrandingUtils.getLogoUrl` fallback. |
| `9aa24f7dce`, `db2e7e9ffe`, `976f1b40a2`, `599578b78f`, `5f9d5c9215`, `212928a23c`, `e58661c2d7` | Root/product POMs and `server-product/.../product/Product*Service` | Retained `-Pce` profile and single-node services (loopback-only Hazelcast with random per-boot credential, in-memory anonymous `ProductChatService` error replies, and null-safe asset directory scans). Added `ProductPullRequestService` binding in `ProductModule` after upstream `4a62e03e3a` moved `DefaultPullRequestService` into `server-ee`, enforcing caller `Subject` scope on both merge and post-merge source branch deletion. |
| `ff7ef36221`, `db2e7e9ffe`, `a1c74063c0`, `0117fbd049`, `1d2da0a466`, `48b62be4cd` | `data/InstanceArchive*`, `data/RepositoryArchiveMode`, `commandhandler/{BackupArchive,RestoreArchive}`, admin backup page | Retained v1 manifest, SHA-256 framing, full/shallow export and offline CLI same-version restore. Hardened with pre-extraction manifest version/disk-space preflight, segment prefix whitelist, bounded streaming extraction, symlink rejection, staged site rollback, isolated shallow `git clone` flags, owner-only `0700`/`0600` permissions, and host-CLI-only destructive restore (`InstanceArchiveRestoreExecutor` removed). |
| `ff7ef36221`, `db2e7e9ffe`, `a1c74063c0` launcher integration | `server-product/wrapper/distribution/bin/`, wrapper importers | Retained `backup-archive`, `restore-archive`, and `enable-internal-login` in Unix/Windows wrapper distribution and importer command lists across upstream wrapper updates. |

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
2. **Partially remediated (`0117fbd049`) — online archives are not a consistent snapshot and DB+site restore remains sequential.**
   `InstanceArchiveManager.exportArchive` exports the database before copying mutable project files.
   `restoreArchive` validates before destructive work and now stages `site/*` replacements with
   automatic directory rollback (`0117fbd049`) if a filesystem replacement fails, though SQL database
   import still runs sequentially before site replacement. Use maintenance-mode CLI (`bin/backup-archive.sh`,
   `bin/restore-archive.sh`) and retain independent database/site backups before destructive recovery.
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
6. **Remediated (`a1c74063c0`) — web restore job lifecycle retired in favor of host CLI.**
   Removed the web multipart archive upload from `DatabaseBackupPage` and deleted
   `InstanceArchiveRestoreExecutor`, restricting destructive snapshot restore to the offline maintenance
   command `bin/restore-archive.sh` (matching upstream `bin/restore-db.sh`).
7. **Remediated (`8659dc192b`) — Discord profile URLs restricted to numeric snowflake IDs.**
   `User` now validates `twitterHandle`, `discordName`, and `githubUsername` with strict `@Pattern`
   constraints, and `UserProfilePanel` only links `https://discord.com/users/<id>` for 17–20 digit
   numeric IDs while rendering non-numeric usernames as non-navigating tooltip badges.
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
11. **Resolved upstream in v17.2.13 — MFA on password-based SSO linking.**
    Upstream `SsoProcessPage.newLinkExistingUserPanel` now enforces `TwoFactorAuthenticationChallengePanel`
    before invoking `linkAccount`, and the fork's `linkAccount` adaptation preserves wallet placeholder
    email exclusion (`SsoAccountHelper.canReconcileEmail`).
12. **Remediated (`599578b78f`) — `ProductClusterService` Hazelcast restricted to loopback and random credential.**
    `ProductClusterService.buildHazelcastConfig()` now sets `clusterName = "gsg-onedev-" + credential`,
    `hazelcast.socket.bind.any = false`, `hazelcast.phone.home.enabled = false`, `publicAddress = 127.0.0.1`,
    interfaces `[127.0.0.1]`, and REST/Memcache disabled.
13. **Remediated (`a1c74063c0`, `0117fbd049`, `1d2da0a466`) — Web archive restore retired and `InstanceArchiveManager` hardened.**
    Removed web snapshot upload from `DatabaseBackupPage`, replaced `ZipUtils.unzip` with bounded
    streaming extraction (`extractArchiveSafely`, rejecting traversal/duplicate entries/bombs and
    symlinks), added staged `restoreSite` rollback, and enforced `0700`/`0600` owner-only permissions
    under `<installDir>/temp` and on exported ZIP archives.
14. **Remediated (`a7b46e9125`) — Self-registration (`SignUpPage`) and `rememberMe` cookies enforce password-disable policy.**
    `SignUpPage` rejects access and submission whenever `SsoAccountHelper.isPasswordAuthenticationDisabled()`
    or `SecuritySetting.isDisableInternalLogin()` (with configured SSO providers) is active, `LoginPage`
    hides the registration link accordingly, and `DefaultRememberMeManager` rejects remembered-cookie
    hydration on new sessions while password login is disabled.
15. **Remediated (`4482a133de`) — Removed external third-party CDN scripts from wallet signing pages.**
    Removed `unpkg.com/ethers` and `bundle.run/bs58` from `EvmSigningPage` and `SolanaSigningPage`,
    replacing them with direct EIP-1193 RPC calls and inlined pure-JS Keccak-256 / EIP-55 and Base58 helpers.
16. **Remediated (`92b140f105`, `54daf27204`) — Raw signed SIWE byte verification, canonical ECDSA recovery, and server-bound signing pages.**
    `SiweMessage` now enforces strict EIP-4361 single-line structure after CRLF-to-LF form transport
    normalization and preserves raw signed wire bytes (`getSignedMessage()`, invalidated on setter mutation);
    `SiweVerifier` enforces unsigned `v` in `{0, 1, 27, 28}`, EIP-2 low-`s` canonical signatures, and single
    `recId = v - 27` recovery; and both signing pages read challenge parameters strictly from session
    `WalletSsoChallenge` and persisted `SsoProvider` configuration while `handleAuthResponse` verifies
    `statement` equality.
17. **Remediated (`bf5adb8835`) — Admin wallet lockout prevented across service/API saves, allowlists, and `SsoProvider` deletion.**
    `SsoConnector.isSubjectPermitted` (overridden by `EvmConnector` and `SolanaConnector`) gates
    `SsoAccountHelper.isPermittedWalletAccount`, and `DefaultSsoProviderService` enforces active
    permitted administrator wallet reachability across both `createOrUpdate` and `delete`.
18. **Remediated (`8659dc192b`) — Social profile handle validation and direct-SSO session rotation.**
    Added `@Pattern` validation on `User` social fields, defensive URL/badge rendering in
    `UserProfilePanel`, pre-auth session replacement on anonymous `SsoProcessPage` initiation, and
    `HttpServletRequest.changeSessionId()` rotation in `SsoProcessPage.afterLogin`.
19. **Remediated (`5f9d5c9215`) — Caller `Subject` scope enforced on post-merge source branch deletion.**
    `ProductPullRequestService.merge` and `autoMerge` pass the caller `Subject` (`actor.asSubject()` for
    automated merges) into `mergeLocked`, so post-merge source branch deletion checks
    `SecurityUtils.canDeleteBranch(subject, request.getSourceProject(), request.getSourceBranch())`
    instead of elevating project-scoped `AccessToken` or OAuth2 grants to `user.asSubject()`.
20. **Remediated (`3e4e18a248`) — Admin wallet lockout prevented across user, group, and membership mutations.**
    `SsoAccountHelper` enforces active, permitted wallet-linked administrator reachability across
    `DefaultUserService.{update,delete,disable,convertToServiceAccount}`,
    `DefaultMembershipService.{delete,syncMemberships}`, and `DefaultGroupService.{update,delete}`
    whenever wallet-only or internal-login-disabled policy is active.
21. **Remediated (`c1baaf6d0d`) — Wallet signing page anti-framing/`no-store` headers and server-side link-tab omission.**
    `EvmSigningPage` and `SolanaSigningPage` override `onConfigure()` to emit `Cache-Control: no-store`,
    `Referrer-Policy: no-referrer`, `X-Frame-Options: DENY`, and
    `Content-Security-Policy: frame-ancestors 'none'; connect-src 'self'; object-src 'none'; base-uri 'self'`;
    `SsoProcessPage` omits `linkExistingUserTab` server-side for wallet connectors or when password login
    is disabled; and both plugins share a deduplicated `HidePasswordLoginBehavior` CSS header ID and
    neutral notice.
22. **Remediated (`48b62be4cd`) — Pre-extraction archive manifest/disk preflight, entry prefix whitelist, and shallow Git clone isolation.**
    `InstanceArchiveManager.preflightArchive` inspects `manifest.json` (capped at 1 MiB) before full
    extraction to fail fast on product/format version mismatches, checks target `FileStore.getUsableSpace()`,
    whitelists allowed ZIP entry prefixes (`manifest.json`, `db/**`, `site/`, `site/projects/**`,
    `site/assets/**`, `site/lib/**`), and passes
    `-c core.hooksPath=/dev/null -c protocol.allow=never -c protocol.file.allow=always` to shallow
    `git clone`.
23. **Remediated (`212928a23c`) — Anonymous `ProductChatService` session replies kept in memory.**
    `ProductChatService.sendRequest` persists unavailable error replies via `dao.persist` only when
    `chat.getUser() != null`, assigning an in-memory anonymous message ID otherwise so anonymous
    `ChatPanel` sessions cannot collide with database `Chat` rows or trigger FK failures.
24. **Remediated (`f60a528e60`) — `PasswordResetPage` disabled under wallet-only policy and `LoginPage` form hidden server-side.**
    `PasswordResetPage` rejects access, mail dispatch, and reset submissions whenever wallet-only or
    internal-login-disabled policy is active, and `LoginPage` hides its password `Form` server-side
    while preserving error feedback without single-provider auto-redirect loops.
25. **Remediated (`3551cbf9d7`, `b5973822a1`, `aa3aed3088`, `41bf27754e`, `cf312d0a93`, `e58661c2d7`) — Solflare wallet compatibility and SSO UX/hygiene polish.**
    `SolanaSigningPage` supports `window.solflare` / Wallet-Standard `connect()` (`provider.publicKey`)
    and raw `Uint8Array` `signMessage()` returns; wallet connectors suggest path-safe `_`-separated
    default usernames (with collision-free suffixing on `SsoProcessPage`) while preserving `...` short
    addresses as `fullName`; blocked `SsoProvider` deletions surface inline error feedback; obsolete
    `HideLinkUserBehavior` classes were deleted; signing pages use Wicket cancel links and deduplicated
    dark-mode-friendly styles; SSO button icons were restored on `LoginPage` and `MySsoAccountsPage`;
    and `ProductModule` / `ProductServletConfigurator` guard missing asset directories.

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
- **16.9.2 / 17.2.0 (security upgrades):** upstream hardened XStream/untrusted deserialization, moved
  cryptography to `CryptoService`, and migrated `AccessToken` storage to SHA-256 `valueHash`.
- **17.0.2:** `X-OneDev-Signature` webhook header now carries lowercase hex HMAC-SHA256 of the raw body
  instead of the raw secret, and custom headers can no longer override it.
- **17.2.12:** MariaDB Connector/J replaces MySQL Connector/J, and bundled MariaDB/PostgreSQL drivers in
  `lib/` take precedence over `site/lib/` (review custom JDBC JARs captured in `InstanceArchiveManager`).

## Repeatable commit-level sync

Use the actual upstream remote and selected stable tag. Keep the recorded upstream commit as a ledger
anchor; do not recreate upstream history with copied files or a squashed patch.

```bash
git status --short
git fetch --no-recurse-submodules upstream --tags
git rev-parse 'v17.2.13^{commit}'
git log --oneline c39ab0606823bbb3b93bd8e797288b4f12e13b01..HEAD
git merge --no-commit --no-ff v17.2.13
# Reconcile this ledger, inspect clean merges, validate, and stage intended resolutions.
git rev-parse 'MERGE_HEAD^{commit}'
# After an authorized merge commit:
git merge-base --is-ancestor 63a129e6d42d9a8b704b0ef91b955848622bfbc0 HEAD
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
bash server-product/wrapper/update.sh check-package server-product/target/onedev-17.2.13.zip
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

### v17.2.13 merge & security remediation qualification (2026-12-25)

- Reconciled upstream `v17.2.13` (`63a129e6d42d9a8b704b0ef91b955848622bfbc0`) in merge commit
  `976f1b40a2`, applied 10 Pass-1 atomic remediation commits (`599578b78f`–`8659dc192b`), 4 Pass-2
  atomic remediation commits (`5f9d5c9215`, `3e4e18a248`, `c1baaf6d0d`, `48b62be4cd`), and 8 Pass-3
  defense-in-depth, wallet-compatibility, and quick-win commits (`212928a23c`, `f60a528e60`,
  `3551cbf9d7`, `b5973822a1`, `aa3aed3088`, `41bf27754e`, `cf312d0a93`, `e58661c2d7`).
- Full isolated-JVM reactor qualification (`mvn -B -Pce -Dmaven.source.skip=true -DreuseForks=false -o package`):
  **711 tests across 184 suites**, `0` failures, `0` errors, `0` skipped, followed by `onedev-17.2.13.zip`
  assembly.
- Wrapper verification (`bash server-product/wrapper/update.sh test` and
  `bash server-product/wrapper/update.sh check-package server-product/target/onedev-17.2.13.zip`):
  all 4 wrapper test suites and distribution archive/agent/product-jar/permission checks passed.
- Current `server-product/target/onedev-17.2.13.zip` SHA-256:
  `2576119d539054b308d85d14ee39d6def3ecfa0bfe92bfc153d962d4c2ec8824`.
- Packaged contents verified: `oem/oem.properties` (`product_name=GSG`), `backup-archive`,
  `restore-archive`, and `enable-internal-login` launchers (`.sh` and `.bat`), EVM/Solana `17.2.13`
  plugin JARs, single managed BouncyCastle version, and zero stale `16.9.1` JARs.
- Scope boundary: isolated-JVM Maven tests and distribution package checks do not replace live
  browser-extension wallet testing, Windows `.bat` execution on Windows hosts, or production database
  upgrade rehearsal on copied deployment data.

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
