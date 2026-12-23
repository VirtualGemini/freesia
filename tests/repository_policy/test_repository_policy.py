"""Policy regression cases use disposable Git repositories, never the project index/history."""

import importlib.util
import io
import subprocess
import tempfile
import unittest
from pathlib import Path
from unittest.mock import patch


MODULE = Path(__file__).resolve().parents[2] / "scripts/repository_policy.py"
SPEC = importlib.util.spec_from_file_location("repository_policy", MODULE)
policy = importlib.util.module_from_spec(SPEC)
SPEC.loader.exec_module(policy)


def message(subject="feat(iam): add account query", extra=""):
    return subject + "\n\nSigned-off-by: Policy Test <policy@example.invalid>\n" + extra


class GitCase(unittest.TestCase):
    def setUp(self):
        self.temporary = tempfile.TemporaryDirectory(prefix="freesia-policy-test-")
        self.addCleanup(self.temporary.cleanup)
        self.root = Path(self.temporary.name)
        self.git("init", "-q", "-b", "main")
        self.git("config", "user.name", "Policy Test")
        self.git("config", "user.email", "policy@example.invalid")
        self.git("config", "commit.gpgSign", "false")
        self.git("config", "core.hooksPath", str(self.root / "disabled-test-hooks"))

    def git(self, *args):
        return subprocess.run(["git", "-C", str(self.root), *args], check=True,
                              stdout=subprocess.PIPE, stderr=subprocess.PIPE, text=True).stdout.strip()

    def write(self, name, content="content\n"):
        path = self.root / name
        path.parent.mkdir(parents=True, exist_ok=True)
        path.write_text(content)

    def commit(self, text=None):
        self.git("add", ".")
        self.git("commit", "-q", "-m", text or message())
        return self.git("rev-parse", "HEAD")

    def foundation(self, maintainers="@VirtualGemini\n"):
        self.write("scripts/repository_policy.py", "# policy initialization marker\n")
        self.write(".github/maintainers.txt", maintainers)
        self.write(".policy-files", ".policy-files\nscripts/**\n.github/**\n")
        return self.commit(message("chore(repo): initialize policy"))


class CommitMessages(GitCase):
    def test_valid_conventional_types_and_real_trailers(self):
        for kind in "feat fix docs style refactor perf test build ci revert chore wip".split():
            with self.subTest(kind=kind):
                policy.validate_message(self.root, message(kind + ": describe change"))

    def test_empty_scope_and_nonconventional_subject_are_rejected(self):
        for subject in ("feat(): broken", "fix code", "fixup! fix(iam): query", "feat(iam): trailing."):
            with self.subTest(subject=subject), self.assertRaises(policy.PolicyError):
                policy.validate_message(self.root, message(subject))

    def test_signoff_in_body_is_not_a_footer(self):
        text = message() + "\nA later paragraph turns the earlier metadata into body text.\n"
        with self.assertRaisesRegex(policy.PolicyError, "Signed-off-by"):
            policy.validate_message(self.root, text)

    def test_missing_or_malformed_signoff_is_rejected(self):
        for text in ("feat(iam): add query\n", message().replace("policy@example.invalid", "invalid")):
            with self.subTest(message=text), self.assertRaisesRegex(policy.PolicyError, "Signed-off-by"):
                policy.validate_message(self.root, text)

    def test_breaking_footer_is_required_and_cannot_be_empty_or_duplicated(self):
        for extra in ("", "BREAKING CHANGE:  \n", "BREAKING-CHANGE: one\nBREAKING CHANGE: two\n"):
            with self.subTest(extra=extra), self.assertRaisesRegex(policy.PolicyError, "(?i)breaking"):
                policy.validate_message(self.root, message("feat(iam)!: reshape login", extra=extra))

    def test_wip_is_local_only(self):
        with self.assertRaisesRegex(policy.PolicyError, "wip"):
            policy.validate_message(self.root, message("wip(iam): query draft"), ready=True)


class HistoryChecks(GitCase):
    def test_source_change_does_not_require_document_edits_or_approval_metadata(self):
        base = self.foundation()
        self.write("freesia-admin/src/Account.java")
        self.write("freesia-web/src/account.ts")
        head = self.commit()
        self.assertEqual(policy.check_range(self.root, base, head), {head})

    def test_later_valid_commit_does_not_excuse_earlier_invalid_metadata(self):
        base = self.foundation()
        self.write("misc.txt")
        self.commit("fix(iam): missing metadata")
        self.write("another.txt")
        head = self.commit(message("docs(repo): record query"))
        with self.assertRaisesRegex(policy.PolicyError, "Signed-off-by"):
            policy.check_range(self.root, base, head)

    def test_bootstrap_never_executes_head_policy_or_calls_github(self):
        self.write("README.md", "before policy\n")
        base = self.commit("chore: initialize")
        self.write("scripts/repository_policy.py", "raise Exception('untrusted head')\n")
        head = self.commit()
        with patch.object(policy, "get_api", side_effect=AssertionError("must not call GitHub")):
            policy.check_pr(self.root, base, head, "VirtualGemini/freesia", "1")

    def test_breaking_commit_with_migration_note_needs_no_companion_file(self):
        base = self.foundation()
        self.write("src/account.java")
        head = self.commit(message("feat(iam)!: reshape account",
                                   extra="BREAKING CHANGE: migrate account consumers\n"))
        self.assertEqual(policy.check_range(self.root, base, head), {head})


class MergeMethods(GitCase):
    def topic_change(self, valid=True):
        base = self.foundation()
        self.git("switch", "-q", "-c", "feat/account-query")
        self.write("src/account.java", "query\n")
        content = self.commit(message() if valid else "feat(iam): missing metadata")
        self.git("switch", "-q", "main")
        return base, content

    def test_default_merge_message_passes_and_source_metadata_is_checked(self):
        base, content = self.topic_change()
        self.git("merge", "--no-ff", "--no-edit", "feat/account-query")
        head = self.git("rev-parse", "HEAD")
        self.assertEqual(set(policy.check_main_update(self.root, base, head)), {content})

    def test_merge_wrapper_cannot_hide_invalid_source_commit(self):
        base, _ = self.topic_change(valid=False)
        self.git("merge", "--no-ff", "--no-edit", "feat/account-query")
        with self.assertRaisesRegex(policy.PolicyError, "Signed-off-by"):
            policy.check_main_update(self.root, base, "HEAD")

    def test_extra_edits_in_a_merge_need_their_own_metadata(self):
        base, content = self.topic_change()
        self.git("merge", "--no-ff", "--no-commit", "feat/account-query")
        self.write("src/additional.java", "extra edit\n")
        self.commit("Merge branch 'feat/account-query'")
        with self.assertRaisesRegex(policy.PolicyError, "subject"):
            policy.check_main_update(self.root, base, "HEAD")
        self.git("commit", "--amend", "-q", "-m", message("fix(iam): include additional query"))
        head = self.git("rev-parse", "HEAD")
        self.assertEqual(set(policy.check_main_update(self.root, base, head)), {content, head})

    def test_conflict_resolution_is_checked_as_a_content_commit(self):
        base = self.foundation()
        self.git("switch", "-q", "-c", "feat/account-query")
        self.write("docs.md", "topic contract\n")
        content = self.commit(message("docs(iam): describe topic query"))
        self.git("switch", "-q", "main")
        self.write("docs.md", "main contract\n")
        before = self.commit(message("docs(iam): describe existing query"))
        self.assertEqual(policy.run_git(self.root, "merge", "--no-ff", "--no-commit",
                                        "feat/account-query", allow_failure=True).returncode, 1)
        self.write("docs.md", "combined contract\n")
        head = self.commit(message("docs(iam): reconcile query contracts"))
        self.assertEqual(set(policy.check_main_update(self.root, before, head)), {content, head})

    def test_squash_commit_keeps_conventional_metadata(self):
        base, _ = self.topic_change()
        self.git("merge", "--squash", "feat/account-query")
        head = self.commit()
        self.assertEqual(set(policy.check_main_update(self.root, base, head)), {head})

    def test_rebased_commits_are_validated_after_fast_forward(self):
        _, _ = self.topic_change()
        self.write("other.txt", "main advances\n")
        before = self.commit(message("chore(repo): record unrelated work"))
        self.git("switch", "-q", "feat/account-query")
        self.git("rebase", "main")
        content = self.git("rev-parse", "HEAD")
        self.git("switch", "-q", "main")
        self.git("merge", "--ff-only", "feat/account-query")
        self.assertEqual(set(policy.check_main_update(self.root, before, "HEAD")), {content})

    def test_initial_main_update_checks_the_root_commit(self):
        self.write("README.md", "foundation\n")
        head = self.commit(message("chore(repo): initialize project"))
        self.assertEqual(set(policy.check_main_update(self.root, "0" * 40, head)), {head})

    def test_rewritten_main_history_is_rejected(self):
        base = self.foundation()
        self.write("other.txt", "later work\n")
        before = self.commit(message("chore(repo): record work"))
        with self.assertRaisesRegex(policy.PolicyError, "preserve the existing history"):
            policy.check_main_update(self.root, before, base)


class ApprovalChecks(GitCase):
    def setUp(self):
        super().setUp()
        self.base = self.foundation()
        self.write("misc.txt")
        self.head = self.commit()

    def pr(self, author="contributor", author_type="User"):
        return {"base": {"sha": self.base}, "head": {"sha": self.head},
                "user": {"login": author, "type": author_type}}

    def review(self, user="VirtualGemini", state="APPROVED", head=None, user_type="User", identifier=1):
        return {"id": identifier, "user": {"login": user, "type": user_type},
                "state": state, "commit_id": head or self.head}

    def check(self, pr, reviews, changed=None):
        policy.trusted_reviews(self.root, self.base, self.head, pr, reviews, changed or set())

    def test_policy_change_needs_trusted_current_head_human_approval(self):
        self.check(self.pr(), [self.review()], changed={"scripts/repository_policy.py"})
        for reviews in ([], [self.review(head=self.base)], [self.review(user_type="Bot")]):
            with self.subTest(reviews=reviews), self.assertRaisesRegex(policy.PolicyError, "trusted maintainer"):
                self.check(self.pr(), reviews, changed={"scripts/repository_policy.py"})

    def test_sole_maintainer_exception_uses_authenticated_pr_author(self):
        self.check(self.pr(author="VirtualGemini"), [], changed={"scripts/repository_policy.py"})
        with self.assertRaises(policy.PolicyError):
            self.check(self.pr(author="VirtualGemini", author_type="Bot"), [], changed={"scripts/repository_policy.py"})

    def test_multiple_maintainers_cannot_approve_their_own_policy_change(self):
        self.write(".github/maintainers.txt", "@VirtualGemini\n@reviewer\n")
        self.base = self.commit(message("chore(repo): add maintainer"))
        self.head = self.base
        with self.assertRaisesRegex(policy.PolicyError, "trusted maintainer"):
            self.check(self.pr(author="VirtualGemini"), [self.review()], changed={"scripts/repository_policy.py"})
        self.check(self.pr(author="VirtualGemini"), [self.review(user="reviewer")], changed={"scripts/repository_policy.py"})

    def test_moving_a_protected_file_still_requires_approval_from_the_base(self):
        self.git("mv", "scripts/repository_policy.py", "moved.py")
        self.head = self.commit(message("chore(repo): relocate policy"))
        pr = self.pr()
        pr["title"] = "chore(repo): relocate policy"
        pr["base"]["ref"] = "main"
        pr["head"]["ref"] = "chore/move-policy"
        with patch.object(policy, "get_api", side_effect=[pr, []]), self.assertRaisesRegex(
                policy.PolicyError, "trusted maintainer"):
            policy.check_pr(self.root, self.base, self.head, "VirtualGemini/freesia", "1")

    def test_code_only_pr_needs_no_per_commit_api_requests(self):
        self.write("src/app.java")
        self.head = self.commit()
        pr = self.pr()
        pr["title"] = "feat(iam): add account query"
        pr["base"]["ref"] = "main"
        pr["head"]["ref"] = "feat/account-query"
        with patch.object(policy, "get_api", side_effect=[pr, []]) as api:
            policy.check_pr(self.root, self.base, self.head, "VirtualGemini/freesia", "1")
            self.assertEqual(api.call_count, 2)

    def test_comment_does_not_withdraw_approval_but_dismissal_and_changes_do(self):
        first = self.review()
        for state, approved in (("COMMENTED", True), ("DISMISSED", False), ("CHANGES_REQUESTED", False)):
            latest = self.review(state=state, identifier=2)
            self.assertEqual(bool(policy.current_approvals([first, latest], self.head)), approved)

    def test_metadata_sha_must_match_checked_current_head(self):
        pr = self.pr()
        pr["head"]["sha"] = self.base
        with self.assertRaisesRegex(policy.PolicyError, "does not match"):
            self.check(pr, [])


class LocalGuards(GitCase):
    def test_main_and_invalid_branch_cannot_commit(self):
        self.foundation()
        with self.assertRaisesRegex(policy.PolicyError, "main"):
            policy.guard_branch(self.root)
        self.git("switch", "-q", "-c", "feat/account-query")
        policy.guard_branch(self.root)
        self.git("switch", "-q", "-c", "feature")
        with self.assertRaisesRegex(policy.PolicyError, "type/kebab-case"):
            policy.guard_branch(self.root)

    def test_main_push_and_main_deletion_are_rejected(self):
        head = self.foundation()
        for local in (head, "0" * 40):
            row = "refs/heads/main " + local + " refs/heads/main " + head + "\n"
            with patch("sys.stdin", io.StringIO(row)), self.assertRaisesRegex(policy.PolicyError, "maintainer"):
                policy.guard_push(self.root, "origin")

    def test_topic_push_validates_complete_range(self):
        base = self.foundation()
        self.git("update-ref", "refs/remotes/origin/main", base)
        self.git("switch", "-q", "-c", "feat/account-query")
        self.write("src/account.java")
        head = self.commit()
        row = "refs/heads/feat/account-query " + head + " refs/heads/feat/account-query " + "0" * 40 + "\n"
        with patch("sys.stdin", io.StringIO(row)):
            policy.guard_push(self.root, "origin")


class PullRequestShape(unittest.TestCase):
    def shape(self):
        return {"title": "feat(iam): add account query", "body": "Describe account query behavior and checks.",
                "base": {"ref": "main"}, "head": {"ref": "feat/account-query"}}

    def test_task_branch_and_description_pass_without_issue(self):
        policy.validate_current_pr(self.shape())

    def test_bad_pr_title_and_target_are_rejected(self):
        for field, value in (("title", "fix things"), ("title", "wip(iam): draft"),
                             ("base", {"ref": "release"}), ("head", {"ref": "feature"})):
            pr = self.shape()
            pr[field] = value
            with self.subTest(field=field), self.assertRaises(policy.PolicyError):
                policy.validate_current_pr(pr)

    def test_issue_number_is_optional_and_not_limited_to_two_digits(self):
        for branch in ("feat/account-query", "feat/01-account-query", "feat/123-account-query"):
            pr = self.shape()
            pr["head"]["ref"] = branch
            with self.subTest(branch=branch):
                policy.validate_current_pr(pr)

    def test_issue_link_does_not_become_a_local_file_requirement(self):
        pr = self.shape()
        pr["body"] += "\nCloses #123"
        policy.validate_current_pr(pr)


class PackageBootstrap(GitCase):
    def test_local_hooks_work_before_frontend_package_is_committed(self):
        self.foundation()
        self.write("scripts/repository_policy.py", MODULE.read_text())
        self.git("switch", "-q", "-c", "chore/01-policy-bootstrap")
        message_file = self.root / "commit-message.txt"
        message_file.write_text(message("chore(repo): initialize workflow"))
        hooks = MODULE.parent.parent / "freesia-web/.husky"
        for name, args in (("pre-commit", []), ("commit-msg", [str(message_file)])):
            result = subprocess.run(["sh", str(hooks / name), *args], cwd=self.root,
                                    text=True, stdout=subprocess.PIPE, stderr=subprocess.PIPE)
            self.assertEqual(result.returncode, 0, result.stdout + result.stderr)

    def test_uncommitted_package_is_not_mistaken_for_committed_ci_source(self):
        base = self.foundation()
        self.write("freesia-admin/pom.xml", "<project/>\n")
        self.assertFalse(policy.package_presence(self.root, "freesia-admin/pom.xml", base))
        self.commit()
        self.assertTrue(policy.package_presence(self.root, "freesia-admin/pom.xml", base))

    def test_existing_backend_cannot_be_deleted_to_skip_ci(self):
        self.foundation()
        self.write("freesia-admin/pom.xml", "<project/>\n")
        base = self.commit()
        (self.root / "freesia-admin/pom.xml").unlink()
        self.commit()
        with self.assertRaisesRegex(policy.PolicyError, "cannot be removed to skip CI"):
            policy.package_presence(self.root, "freesia-admin/pom.xml", base)

    def test_existing_frontend_cannot_be_deleted_to_skip_ci(self):
        self.foundation()
        self.write("freesia-web/package.json", "{}\n")
        base = self.commit()
        (self.root / "freesia-web/package.json").unlink()
        self.commit()
        with self.assertRaisesRegex(policy.PolicyError, "cannot be removed to skip CI"):
            policy.package_presence(self.root, "freesia-web/package.json", base)


if __name__ == "__main__":
    unittest.main()
