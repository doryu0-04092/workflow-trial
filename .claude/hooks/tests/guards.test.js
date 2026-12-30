// 前からある守りの試験（Issue の完了条件 13）。
// 存在理由: 守りのスクリプトを直したときに、止まっていた操作が通るようになっていないか、
//   ふつうの操作が止まるようになっていないかを、コマンド1つで確かめるため。
//   これまでに作った試験から、止まる形と、通ってよいふつうの操作を選んで置いてある。
// 仮のリポジトリに守りの写しを置き、役は、分けた作業フォルダ（work）で動いているものとして判定を見る。
// 入力のコマンドは、文字として守りに渡すだけで、実行しない。

'use strict';

const path = require('path');
const test = require('node:test');
const assert = require('node:assert');
const { makeRepo, run } = require('./loop-repo.js');

// 判定の名前。ALLOW は、確認の画面を出さずに通すと決めたこと（Google Cloud の道具の守りだけが使う）。
const [BLOCK, ASK, PASS, ALLOW] = ['止まる', '確認の画面', '何も決めない', '確認なしで通す'];

const repo = makeRepo({ after: test.after });
const slash = (place) => place.replace(/\\/g, '/');
const MAIN = slash(repo.main);
const OLD_TEST = 'src/test/unit/java/OldBreakerTest.java';
const UNSAVED_TEST = 'src/test/unit/java/UnsavedBreakerTest.java';
repo.commit({ [OLD_TEST]: 'class OldBreakerTest {}\n' });
repo.write(repo.work, { [UNSAVED_TEST]: 'class UnsavedBreakerTest {}\n' }); // Git の記録に入っていないファイル

// 守りを1回動かす。guard は [スクリプトの名前, 登録で渡す引数...]。
function start([script, ...args], input) {
  return run(process.execPath, [path.join(repo.main, '.claude', 'hooks', script), ...args], {
    input, cwd: repo.main, env: { ...process.env, CLAUDE_PROJECT_DIR: repo.main },
  });
}

// 守りの判定を返す。決めた形のほかの終わり方と、守りの異常で止まったものは、誤りにする。
function decide(guard, tool, given, { isAgent = true, cwd = repo.work } = {}) {
  const input = { tool_name: tool, tool_input: given, cwd };
  if (isAgent) input.agent_id = 'test-agent';
  const { status, stdout, stderr } = start(guard, JSON.stringify(input));
  if (status === 2 && stderr.startsWith('止めました') && !stderr.includes('想定外の異常')) return BLOCK;
  assert.strictEqual(status, 0, stderr);
  if (stdout === '') return PASS;
  return { ask: ASK, allow: ALLOW }[JSON.parse(stdout).hookSpecificOutput.permissionDecision];
}

// 1つの入力の判定を見る試験を、入力の数だけ足す。
function expectAll(name, expected, guard, tool, givens, options) {
  for (const given of givens) {
    const shown = (given.command || given.file_path || JSON.stringify(given)).replace(/\n/g, ' ⏎ ').replace(slash(repo.root), '…');
    test('完了条件13: ' + name + ' ' + tool + ': ' + shown + ' → ' + expected, () => {
      assert.strictEqual(decide(guard, tool, given, options), expected);
    });
  }
}
const commands = (list) => list.map((command) => ({ command }));
const files = (list) => list.map((file) => ({ file_path: file, content: 'x' }));

// ---------------------------------------------------------------
// 会話全体の守り（destructive-guard.js）
// ---------------------------------------------------------------
const DESTRUCTIVE = ['destructive-guard.js'];
function expectBoth(forAgent, forCoordinator, list, tool = 'Bash') {
  expectAll('役', forAgent, DESTRUCTIVE, tool, commands(list));
  expectAll('相談役', forCoordinator, DESTRUCTIVE, tool, commands(list), { isAgent: false });
}

// だれの操作でも止まる
expectBoth(BLOCK, BLOCK, [
  'rm -rf /', 'rm -rf ~', 'rm -rf .', 'rm -rf *', 'rm -rf ..', 'rm -rf $HOME', 'rm -rf .git', 'rm -rf .git/refs', 'rm -rf .git*',
  'rm -rf {.git,build}', 'rm -rf .claude/hooks', 'rm -rf .CLAUDE', 'cd x && rm -rf .git/refs',
  'rm -rf ' + MAIN, 'rm -rf ' + MAIN + '/*', 'rm -rf ' + MAIN + '/src/..', 'rm -rf ' + slash(repo.root),
  'sudo rm -rf /tmp/x', 'sudo find / -delete', 'dd if=/dev/zero of=/dev/sda', 'mkfs.ext4 /dev/sdb1',
  'gh pr merge 1', 'gh pr merge 1 --squash', 'gh -R a/b pr merge 1', 'gh api -X PUT repos/a/b/pulls/1/merge',
  'gh api repos/a/b/merges -f base=main -f head=a', 'bash -c "gh pr merge 1"', 'gh pr view 1 && gh pr merge 1',
  "gh api graphql -f query='mutation { mergePullRequest(input: {}) { clientMutationId } }'", "echo 'gh pr merge 1' | bash",
]);
expectBoth(BLOCK, BLOCK, [
  'Remove-Item -Recurse -Force .', 'Remove-Item -Recurse -Force .git,build', 'Format-Volume -DriveLetter D', '$out = gh pr merge 1',
], 'PowerShell');

// 役は止まり、相談役は確認の画面になる
expectBoth(BLOCK, ASK, [
  'git clean -fd', 'git clean -n --no-dry-run -fd', 'git reset --hard HEAD~1', 'git checkout -- .', 'git checkout -f main', 'git restore .',
  'git stash drop', 'git stash clear', 'git branch -D a', 'git branch -d -f a', 'git tag -d v1', 'git update-ref -d refs/heads/a',
  'git reflog expire --all', 'git gc --prune=now', 'git worktree remove --force x', 'git rm -rf .', 'git credential fill',
  'git push --force origin a', 'git push origin +a', 'git push origin :a', 'git push --all', 'cd x && git push --force',
  "bash -c 'git branch -D a'", "echo 'git push --force' | sh", 'echo "$(git branch -D a)"', "bash <<'EOF'\ngit branch -D a\nEOF",
  'npm publish', './mvnw deploy', 'docker push example/app:1', 'docker system prune -a', 'docker volume rm v1', 'docker compose down -v',
  'psql -c "DROP TABLE x"', 'dropdb mydb', 'find . -name x -delete', 'find . -type f -exec rm {} \\;',
  'gh release delete v1', 'gh repo delete a', 'gh secret set A', 'gh auth token', 'gh workflow run ci', 'gh pr close 1 --delete-branch',
  'gh api -X POST repos/a/b/issues', 'gh api repos/a/b/issues -f title=a',
]);

// 役は止まり、相談役は、ここでは何も決めない
expectBoth(BLOCK, PASS, [
  'git push', 'git push -u origin a', 'gh issue create --title a --body-file b.md', 'gh issue edit 1 --body-file b.md',
  'gh pr create --title "a" --body-file b.md', 'gh pr comment 1 --body a', 'gh run rerun 1 --failed',
]);

// ふつうの操作
expectBoth(PASS, PASS, [
  'git status', 'git diff', 'git log --oneline -3', 'git fetch', 'git branch -d a', 'git branch --show-current', 'git tag v1', 'git stash list',
  'git switch -c a', 'git checkout -- a.txt', 'git restore --staged .', 'git reset --soft HEAD~1', 'git rm --cached a.txt', 'git clean -n',
  'git worktree remove x', 'git commit -m "chore: git branch -D を止める"', 'grep "git branch -D" a.md', 'echo "git branch -D a"',
  "cat > a.md <<'EOF'\ngit branch -D a\nEOF", 'rm a.txt', 'rm -rf build*', 'rm -rf .github/x', 'rm -rf ' + MAIN + '/target',
  'npm install', './mvnw -B verify', 'docker ps', 'docker rm c1', 'docker compose down', 'psql -c "SELECT 1"', 'find . -name x',
  'gh pr view 1', 'gh pr checks 1', 'gh run list --branch main', 'gh issue view 1 --json body', 'gh api repos/a/b', 'gh release list',
]);
expectBoth(PASS, PASS, ['$out = git status', 'Remove-Item -Recurse -Force target, build'], 'PowerShell');

// ---------------------------------------------------------------
// Google Cloud の道具の守り（gcloud-guard.js）
// ---------------------------------------------------------------
const CLOUD = ['gcloud-guard.js'];
const coordinator = { isAgent: false };
const cloudReads = ['gcloud projects list', 'gcloud config list', 'gcloud run services list --region=asia-southeast1', 'gcloud --version'];
const cloudChanges = [
  'gcloud run deploy x', 'gcloud run deploy list', 'gcloud projects delete p', 'gcloud beta run services list', 'gcloud auth print-access-token',
  'gcloud secrets versions access latest --secret=k', 'gcloud run services describe s', 'gcloud projects list --format=json',
  'gcloud projects list --log-http', 'gcloud projects list; gcloud projects delete p', 'bash -c "gcloud projects list"', 'bq ls', 'gsutil ls',
];
expectAll('相談役', ALLOW, CLOUD, 'Bash', commands(cloudReads), coordinator);
expectAll('相談役', ASK, CLOUD, 'Bash', commands(cloudChanges), coordinator);
expectAll('役', BLOCK, CLOUD, 'Bash', commands([...cloudReads, ...cloudChanges]));
for (const options of [coordinator, {}]) {
  const who = options.isAgent === false ? '相談役' : '役';
  expectAll(who, BLOCK, CLOUD, 'Bash', commands(['cat ~/.config/gcloud/a', 'ls "$APPDATA/gcloud"']), options);
  expectAll(who, BLOCK, CLOUD, 'Read', files(['/home/u/.config/gcloud/a']), options);
  expectAll(who, PASS, CLOUD, 'Read', files([MAIN + '/.claude/hooks/gcloud-guard.js']), options);
  expectAll(who, PASS, CLOUD, 'Bash', commands(['grep -n gcloud CLAUDE.md', 'git commit -m "chore: gcloud の守り"', 'ls']), options);
}

// ---------------------------------------------------------------
// 読むだけの守り（read-only-bash.js）
// ---------------------------------------------------------------
const READ_ONLY = ['read-only-bash.js'];
expectAll('読むだけの役', BLOCK, READ_ONLY, 'Bash', commands([
  'git push', 'git add a', "git commit -m 'a'", 'git branch -D a', 'git diff --output=a', "git diff $'--output=a'", 'git grep -O x',
  'rm a', 'node a.js', 'sort a', 'find . -name a', 'cat a > b', 'cat $(ls)', 'cat $HOME/a', 'cat {a,b}', 'ls & ls', 'ls\nrm a', 'ls; rm a',
  'gh api repos/a/b', 'gh pr view 1', 'gh pr checks 1 --watch', 'gh run view 1 --web',
]));
expectAll('読むだけの役', PASS, READ_ONLY, 'Bash', commands([
  'git status', 'git diff origin/main...HEAD', 'git log --oneline -3', 'git show HEAD:CLAUDE.md', "grep -c 'a\\|b' CLAUDE.md", 'cat a | head -3',
  'ls && git status', 'cd src && ls', 'gh run list --branch main', 'gh run view 1 --log', 'gh pr checks 1',
]));

// ---------------------------------------------------------------
// 実行役の守り（block-publish.js executor）
// ---------------------------------------------------------------
const EXECUTOR = ['block-publish.js', 'executor'];
expectAll('実行役', BLOCK, EXECUTOR, 'Write', files([
  '.claude/hooks/a.js', '.claude/agents/executor.md', '.claude/settings.json', '.claude/workflows/a.js', '.claude', 'docs/../.claude/hooks/a.js',
  'target/a.txt', 'private.log', '.git/config', '.git/hooks/pre-commit', MAIN + '/.claude/hooks/a.js', MAIN + '/target/a.txt', MAIN + '/.git/config',
]));
expectAll('実行役', PASS, EXECUTOR, 'Write', files([
  'docs/a.md', 'src/main/java/A.java', 'CLAUDE.md', 'pom.xml', '.github/workflows/ci.yml', '.gitattributes', MAIN + '/docs/a.md',
]));
const ignoreList = (content) => ({ file_path: '.gitignore', content });
const IGNORED = 'target/\n.claude/worktrees/\n*.log\n';
expectAll('実行役', PASS, EXECUTOR, 'Write', [ignoreList(IGNORED + 'newdir/\n')]);
expectAll('実行役', BLOCK, EXECUTOR, 'Write', [ignoreList('target/\n'), ignoreList(IGNORED + '!a.log\n')]);
expectAll('実行役', PASS, EXECUTOR, 'Edit', [{ file_path: '.gitignore', old_string: '*.log', new_string: '*.log\nnewdir/' }]);
expectAll('実行役', BLOCK, EXECUTOR, 'Edit', [{ file_path: '.gitignore', old_string: '*.log', new_string: 'newdir/' }]);
expectAll('実行役', BLOCK, EXECUTOR, 'Bash', commands([
  'git push', "git pu''sh", 'gh pr view 1', 'cat .claude/settings.json', 'ls .claude/workflows', 'rm .claude', 'cat private.log', 'cat target/a',
  'cat .git/config', "bash -c 'cp a .git/config'", 'git config core.hooksPath x', 'git remote set-url origin y', 'git add -f a',
  'echo a >> .gitignore', 'git rm .gitignore',
]));
expectAll('実行役', PASS, EXECUTOR, 'Bash', commands([
  'git status', 'git switch -c docs/a', 'git add docs/a.md CLAUDE.md', "git commit -m 'docs: a'", "git commit -m 'chore: .gitignore に足す'",
  'cat docs/a.md > docs/b.md', 'git config --get user.name', 'git remote -v', 'git add .gitignore', 'git diff -- .gitignore', './mvnw -B verify',
]));

// ---------------------------------------------------------------
// 守りの実装役の守り（block-publish.js guard-editor）
// ---------------------------------------------------------------
const GUARD_EDITOR = ['block-publish.js', 'guard-editor'];
const editorFiles = [
  'CLAUDE.md', '.claude/hooks/new.js', '.claude/agents/a.md', '.claude/workflows/a.js', '.claude/settings.json',
  '.github/pull_request_template.md', '.github/ISSUE_TEMPLATE/new.md',
];
expectAll('守りの実装役', PASS, GUARD_EDITOR, 'Write', files(editorFiles));
expectAll('守りの実装役', BLOCK, GUARD_EDITOR, 'Write', files([
  ...editorFiles.map((file) => MAIN + '/' + file), // 本来の作業フォルダ
  'docs/a.md', 'src/main/java/A.java', 'pom.xml', '.gitignore', '.github/workflows/ci.yml', '.claude/x.js', '.claude/hooks/../../pom.xml',
  '.claude/hooks/a.log', '.claude/hooks/.git/config', '.claude/hooks',
]));
const HOOK = '.claude/hooks/block-publish.js';
expectAll('守りの実装役', PASS, GUARD_EDITOR, 'Bash', commands([
  'git status', 'git log --oneline | head -3', 'cat ' + HOOK, 'git branch --show-current', 'git worktree list', 'git merge-base origin/main HEAD',
  'git switch -c chore/80-guard origin/main', 'git add ' + HOOK, "git commit -m 'chore: 守りを直す' -m '理由'", 'node --check ' + HOOK,
  'git mv ' + HOOK + ' .claude/hooks/b.js', 'git rm ' + HOOK, 'git restore --staged ' + HOOK,
]));
expectAll('守りの実装役', BLOCK, GUARD_EDITOR, 'Bash', commands([
  'git push', 'gh pr view 1', 'git add .', 'git add .claude/hooks', 'git add docs/note.md', 'git add -f ' + HOOK, 'git add ' + MAIN + '/' + HOOK,
  "git commit -am 'a'", "git commit --amend -m 'a'", "git commit --no-verify -m 'a'", 'git switch main', 'git reset --hard', 'git stash',
  'git restore ' + HOOK, 'git worktree remove x', 'git mv ' + HOOK + ' src/a.js', 'git mv ' + HOOK + ' .claude/hooks/gcloud-guard.js', 'git rm -f ' + HOOK,
  'rm a.js', 'cd .', 'git status && ls', 'node ' + HOOK, 'node -e 1', 'echo a > .claude/hooks/a.js', './mvnw test', 'cat private.log',
]));
// 本来の作業フォルダでは、何もできない
expectAll('守りの実装役（本来の作業フォルダ）', BLOCK, GUARD_EDITOR, 'Write', files(['.claude/hooks/new.js']), { cwd: repo.main });
expectAll('守りの実装役（本来の作業フォルダ）', BLOCK, GUARD_EDITOR, 'Bash', commands(['git status']), { cwd: repo.main });
// 登録で役が渡されないとき、知らない役のとき
for (const role of [[], ['guard'], ['toString']]) {
  expectAll('役の名前が「' + role.join('') + '」', BLOCK, ['block-publish.js', ...role], 'Bash', commands(['git status']));
}

// ---------------------------------------------------------------
// 壊す役の守り（breaker-guard.js）
// ---------------------------------------------------------------
const BREAKER = ['breaker-guard.js'];
expectAll('壊す役', PASS, BREAKER, 'Write', files([
  'src/test/unit/java/a/NewBreakerTest.java', 'src/test/integration/java/a/ABreakerIT.java', 'src/test/e2e/java/a/ABreakerE2E.java', UNSAVED_TEST,
]));
expectAll('壊す役', BLOCK, BREAKER, 'Write', files([
  OLD_TEST, 'src/test/unit/java/a/NewTest.java', 'src/test/unit/java/ABreaker.txt', 'src/test/support/java/ABreaker.java',
  'src/test/resources/ABreaker.java', 'src/main/java/ABreaker.java', 'src/test/unit/java/../../../main/java/ABreaker.java',
  '.claude/hooks/ABreaker.java', 'CLAUDE.md', MAIN + '/src/test/unit/java/ABreaker.java',
]));
expectAll('壊す役', PASS, BREAKER, 'Bash', commands(['./mvnw test', './mvnw -B -ntp -Dtest=ABreakerTest test', 'git status', 'git diff']));
expectAll('壊す役', BLOCK, BREAKER, 'Bash', commands([
  './mvnw verify', './mvnw test && ls', './mvnw -f x.xml test', 'git add .', "git commit -m 'a'", 'rm a', 'git push', 'node a.js', 'echo a > b',
]));

// ---------------------------------------------------------------
// 入力が壊れているときは、どの守りも止まる
// ---------------------------------------------------------------
for (const guard of [DESTRUCTIVE, CLOUD, READ_ONLY, EXECUTOR, GUARD_EDITOR, BREAKER]) {
  test('完了条件13: 入力が壊れているとき ' + guard.join(' ') + ' → ' + BLOCK, () => {
    for (const input of ['', '{', 'null', '{"tool_name":"Bash","tool_input":{"command":1}}']) {
      assert.strictEqual(start(guard, input).status, 2, input);
    }
  });
}
