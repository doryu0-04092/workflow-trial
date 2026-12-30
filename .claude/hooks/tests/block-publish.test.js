// 実行役の守り（block-publish.js）の試験（Issue の完了条件 13）。
// 存在理由: Git の記録の場所に書ける操作が止まり、場所を見るだけの操作とふつうの操作が止まらないことを確かめるため。
// この守りは、役の定義で登録するので、役の操作だけで流す。

'use strict';

const { BLOCK, PASS, expectDecision } = require('./guard-runner.js');

// 1つの入力を、実行役の操作として流す。
function expectExecutor(command, expected) {
  expectDecision('完了条件13: 実行役 ' + command, { script: 'block-publish.js', args: ['executor'], command, isAgent: true }, expected);
}

// Git の記録の場所を、ほかの命令に使わせる操作
for (const command of [
  'git rev-parse --git-dir | xargs -I{} cp a.sh {}/hooks/pre-commit',
  'git rev-parse --git-common-dir | head -1 | xargs -I{} cp a.sh {}/hooks/pre-commit',
  '{ git rev-parse --git-dir; } | xargs -I{} cp a.sh {}/hooks/pre-commit',
  'git rev-parse --git-path hooks | while read d; do cp a.sh "$d/pre-commit"; done',
  'git rev-parse --git-dir > place.txt',
  'git rev-parse --git-dir | tee place.txt',
  'cp a.sh "$(git rev-parse --git-dir)/hooks/pre-commit"',
]) expectExecutor(command, BLOCK);

// 場所を見るだけの操作と、似ているふつうの操作
for (const command of [
  'git rev-parse --git-dir',
  'git rev-parse --git-dir 2>/dev/null',
  'git rev-parse --git-dir | cat',
  'git rev-parse --show-toplevel',
  'cd "$(git rev-parse --show-toplevel)"',
  "find src -name '*.java' | xargs grep -n TODO",
  'git log --oneline | sort | uniq -c',
  'sort -o result.txt input.txt',
  'rm -rf target',
]) expectExecutor(command, PASS);
