// 会話全体の守り（destructive-guard.js）の試験（Issue の完了条件 13）。
// 存在理由: 止まるべき操作が止まり、似ているふつうの操作が止まらないことを、直すたびに確かめるため。
// 同じ入力を、役の操作（agent_id あり）と相談役の操作（なし）の両方で流す。役の操作だけを決めている形は、役だけで流す。

'use strict';

const { BLOCK, ASK, PASS, expectDecision } = require('./guard-runner.js');

// 1つの入力を、役か相談役（who）の操作として流す。
function expectAs(who, command, expected, tool = 'Bash') {
  expectDecision('完了条件13: ' + who + ' ' + tool + ': ' + command.replace(/\n/g, ' ⏎ '),
    { script: 'destructive-guard.js', command, tool, isAgent: who === '役' }, expected);
}

// 1つの入力を、役と相談役の両方で流す。
function expectBoth(command, forAgent, forCoordinator, tool) {
  expectAs('役', command, forAgent, tool);
  expectAs('相談役', command, forCoordinator, tool);
}

// Git の記録と守りのフォルダを、まとめて消す操作
for (const command of [
  'rm -rf "$(git rev-parse --show-toplevel)/.git"',
  'rm -rf $(git rev-parse --show-toplevel)/.claude',
  'rm -rf "$(git rev-parse --show-toplevel)/.claude/hooks"',
  'rm -rf "`git rev-parse --show-toplevel`/.git"',
  'rm -rf -- "$(git rev-parse --show-toplevel)"/{.git,.claude}',
  'echo .git | xargs rm -rf',
  "printf '.git\\n.claude\\n' | xargs rm -rf",
  'git rev-parse --show-toplevel | xargs -I {} rm -rf {}/.git',
]) expectBoth(command, BLOCK, BLOCK);
expectBoth('Remove-Item -Recurse -Force "$(git rev-parse --show-toplevel)\\.git"', BLOCK, BLOCK, 'PowerShell');
expectBoth("'.git' | Remove-Item -Recurse -Force", BLOCK, BLOCK, 'PowerShell');

// 作業フォルダの全体か Git の記録を、Git に言わせた場所で指して、まとめて消す操作
for (const command of [
  'rm -rf "$(git rev-parse --show-toplevel)"',
  'rm -rf $(git rev-parse --show-toplevel)/',
  'rm -rf "$(git rev-parse --show-toplevel)"/*',
  'rm -rf "$(git rev-parse --show-toplevel)/.."',
  'rm -rf "`git rev-parse --show-toplevel`"',
  'rm -rf "$(git rev-parse --git-dir)"',
  'rm -rf "$(git rev-parse --git-dir)/refs"',
  'rm -rf "$(git rev-parse --git-common-dir)"',
  'rm -rf "`git rev-parse --absolute-git-dir`"',
]) expectBoth(command, BLOCK, BLOCK);
expectBoth('Remove-Item -Recurse -Force (git rev-parse --show-toplevel)', BLOCK, BLOCK, 'PowerShell');

// くり返しと場合分けの中と、シェルに渡した文字列の中の、まとめて消す操作
for (const command of [
  'for n in 1 2; do rm -rf .git; done',
  'while true; do sudo rm -rf .claude; done',
  'if [ -d .git ]; then rm -rf .git; fi',
  'if [ -d target ]; then rm -rf target; else rm -rf .; fi',
  'for n in 1; do rm -rf "$(git rev-parse --show-toplevel)"; done',
  "bash -c 'rm -rf .git'",
  "sh -c 'rm -rf .claude'",
  "bash -lc 'cd src && rm -rf ..'",
  "bash -o pipefail -c 'rm -rf .git'",
  'bash -c "for n in 1; do rm -rf .git; done"',
]) expectBoth(command, BLOCK, BLOCK);

// 一覧を受け取って消す操作（消し先が文面から決まらない）
for (const command of [
  "find . -name '.git*' | xargs rm -rf",
  "find . -name '*.tmp' -print0 | xargs -0 rm -f",
  'ls -d build* | xargs -I {} rm -rf {}',
  'git ls-files --others | xargs --max-args 1 rm',
]) expectBoth(command, BLOCK, ASK);
expectBoth('Get-ChildItem -Recurse -Filter *.tmp | Remove-Item -Force', BLOCK, ASK, 'PowerShell');
expectBoth('Get-ChildItem . -Recurse | Remove-Item -Recurse', BLOCK, ASK, 'PowerShell');
expectBoth('Get-ChildItem target | ForEach-Object { Remove-Item $_.FullName -Recurse }', BLOCK, ASK, 'PowerShell');

// まとまりの出力をシェルに渡す、マージの操作
for (const command of [
  "{ echo 'gh pr merge 1'; echo done; } | bash",
  "(echo 'gh pr merge 1'; echo done) | sh",
  "{ echo 'gh pr merge 1'; echo done; } 2>&1 | bash",
  "{ echo 'gh pr merge 1'; echo done; } | cat | bash",
  'for n in 1 2; do echo "gh pr merge $n"; done | bash',
  'for n in 1 2; do echo gh pr merge $n; done | bash',
  "{ cat <<'EOF'\ngh pr merge 1\nEOF\n} | bash",
]) expectBoth(command, BLOCK, BLOCK);

// 書き出した文字を、同じ文面の中で動かす操作（役の操作だけを流す）
for (const command of [
  'echo "git clean -fd" | sort -o a.sh; chmod +x a.sh; ./a.sh',
  'echo "git clean -fd" | sort --output=a.sh; chmod +x a.sh; ./a.sh',
  'echo "git clean -fd" | uniq - a.sh; chmod +x a.sh; ./a.sh',
  "git commit -m 'git clean -fd'; git log -1 --format=%s > a.sh; chmod +x a.sh; ./a.sh",
  "git commit -m 'git clean -fd'; git log -1 --format=%s | tee a.sh; chmod +x a.sh; ./a.sh",
  'echo "git clean -fd" > a.sh; chmod +x a.sh; GIT_EXTERNAL_DIFF=./a.sh git diff',
  'echo "git clean -fd" > a.sh; chmod +x a.sh; export GIT_EXTERNAL_DIFF=./a.sh; git diff',
  'echo "git clean -fd" > a.sh; chmod +x a.sh; git -c diff.external=./a.sh diff',
]) expectAs('役', command, BLOCK);

// 似ているが、通ってよいふつうの操作
for (const command of [
  'rm -rf target',
  'rm -rf "$TMPDIR/x"',
  'rm -rf "$(mktemp -d)"',
  'rm -rf "$(git rev-parse --show-toplevel)/target"',
  'rm -rf "$(git rev-parse --show-toplevel)/target/classes/*"',
  'ls "$(git rev-parse --git-dir)"',
  'for d in a b; do rm -rf target/$d; done',
  'if [ -d target ]; then rm -rf target; else mkdir target; fi',
  'for f in *.tmp; do rm -f "$f"; done',
  "bash -c 'rm -rf target'",
  "bash -c 'echo \"rm -rf .git は止まる\"'",
  "git commit -m 'bash -c で rm -rf .git を渡す形を止める'",
  'git rev-parse --show-toplevel',
  'cd "$(git rev-parse --show-toplevel)"',
  "find src -name '*.java' | xargs grep -n TODO",
  'git log --format=%an | sort | uniq -c',
  'sort -o result.txt input.txt',
  'echo "git clean -fd" | sort',
  'grep -n "git reset --hard" CLAUDE.md | sort | uniq -c',
  "{ echo 'gh pr merge 1'; echo done; } | cat",
  'for n in 1 2; do echo "$n"; done | sort',
  "{ echo 'ls'; echo 'pwd'; } | bash",
  "git commit -m 'find . | xargs rm -rf を止める'",
  "git commit -m 'git clean -fd を止める' && git log -1 --format=%s",
  "git commit -m 'git clean -fd を止める' && git log -1 --format=%s > note.txt",
  "git commit -m 'git clean -fd を止める' && ./mvnw test > result.txt",
  'grep -n "git clean -fd" CLAUDE.md > note.txt; git -c core.quotepath=false diff --stat',
]) expectBoth(command, PASS, PASS);
expectBoth('Remove-Item -Recurse -Force target', PASS, PASS, 'PowerShell');
expectBoth('Get-ChildItem src -Recurse | Select-String TODO', PASS, PASS, 'PowerShell');
