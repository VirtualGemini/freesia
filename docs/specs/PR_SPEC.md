<h1 align="center" id="top">Branches and pull requests</h1>
<p align="center">Task branch → Pull request → Human review → Maintainer merge</p>
<p align="center">English | <a href="./PR_SPEC.zh-CN.md">简体中文</a></p>

## Start a task

Create one `type/kebab-case` branch per task from current `main`. Inspect the working tree and preserve existing changes first. Issue numbers are optional.

```sh
git fetch origin
git switch main
git pull --ff-only origin main
git switch -c feat/account-query
```

**Authorization:** Respect the user's limits on commits and publication. Agents must not commit or push directly to `main`, merge PRs, enable auto-merge or bypass checks. Publish a task branch only when authorized.

## Validate and commit

| Change | Validation |
| --- | --- |
| Backend | Run `mvn test` in `freesia-admin/` with real PostgreSQL and Valkey test containers |
| Frontend | Run `pnpm lint`, `pnpm test` and `pnpm build` in `freesia-web/` and verify affected interactions |
| Documentation or workflow | Run `make check-policy` and verify affected links |
| Application delivery | Run `make check-test-docker` against the actual test Compose stack. Verify all four services, readiness and same-origin HTTP checks |

Temporary containers do not replace Compose verification. If the V1 checksum differs, preserve existing data and resolve the mismatch explicitly. Never mask it with `repair` or by disabling validation.

Stage only intended changes, review `git diff --cached` and `git diff --cached --check`, and sign off under the [commit guidelines](./COMMIT_SPEC.md). Before publishing, opening a PR or marking it ready, run:

```sh
make check
make check-commits BASE_REF=origin/main HEAD_REF=HEAD
```

Husky checks the branch, staged code and commit message, then checks the full range before push. CI verifies independently. Clean merge wrappers are exempt from message checks, but source commits, conflict resolutions and extra edits are not.

## Request review

- Target `main` with a Conventional Commits title. Use the [template](../../.github/pull_request_template.md) to explain the issue, behavior, scope, executed checks and limitations. Use Draft for unfinished work.
- Before introducing runtime dependencies, discuss purpose, license, alternatives and removal cost with a maintainer. Upgrade dependencies in separate PRs.
- Get maintainer confirmation in an issue or PR before breaking published API, database, configuration or UI contracts. Link the decision and include migration and rollback steps.
- Human reviewers check behavior, module boundaries, permissions, transactions, failure handling and tests. Resolve high or critical risks. Fix medium risks or record the maintainer’s acceptance. Authors and agents do not approve their own changes.

## Trusted checks and merge

[CI](../../.github/workflows/ci.yml) checks the backend, frontend and repository. [Trusted Policy](../../.github/workflows/policy.yml) runs only the trusted base policy and reads PR code as Git data. Never execute untrusted code under `pull_request_target`.

[CODEOWNERS](../../.github/CODEOWNERS) protects the [policy files](../../.policy-files). Changes require a human [maintainer](../../.github/maintainers.txt) approval on the current head. A sole maintainer author is exempt only from this script check, not platform rules. Rerun Trusted Policy after approval and review again after new commits.

Once required checks pass and discussions are resolved, a maintainer manually merges by merge commit, squash or rebase. Do not rewrite shared history. Verify `main` CI before cleaning up the branch.
