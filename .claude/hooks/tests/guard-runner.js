// 守りの試験で、守りのスクリプトを動かすための、共通の部品。
// 存在理由: Claude Code が呼ぶときと同じ形（子のプロセス、標準入力の JSON、終了コードと標準出力）で判定を見るため。
// 入力のコマンドは、文字として守りに渡すだけで、実行しない。
// 試験の流し方（リポジトリの一番上で）: node --test ".claude/hooks/tests/*.test.js"

'use strict';

const path = require('path');
const test = require('node:test');
const assert = require('node:assert');
const { spawnSync } = require('child_process');

// 試験するスクリプトの置き場所と、それが入っている作業フォルダの一番上。
const HOOKS = path.resolve(__dirname, '..');
const ROOT = path.resolve(HOOKS, '..', '..');

// 判定の名前。止まる、確認の画面、何も決めない（通る）。
const BLOCK = '止まる';
const ASK = '確認の画面';
const PASS = '何も決めない';

// 守りを1回動かして、判定を返す。決めた3つのほかの終わり方は、誤りにする（守りの異常を、通ったと取り違えないため）。
//   script: スクリプトの名前。args: 登録で渡す引数（役の名前）。
//   command: 判定するコマンド。tool: 道具の名前。isAgent: 役の操作か。
function runGuard({ script, args = [], command, tool = 'Bash', isAgent = false }) {
  const input = { tool_name: tool, tool_input: { command }, cwd: ROOT };
  if (isAgent) input.agent_id = 'test-agent';
  const result = spawnSync(process.execPath, [path.join(HOOKS, script), ...args], {
    input: JSON.stringify(input),
    encoding: 'utf8',
    cwd: ROOT,
    env: { ...process.env, CLAUDE_PROJECT_DIR: ROOT },
    timeout: 60000,
    windowsHide: true,
  });
  if (result.error) throw result.error;
  // 異常で止まったときも終了コードは 2 になるので、決めた判定で止まったものだけを「止まる」とする。
  if (result.status === 2 && result.stderr.startsWith('止めました: ') && !result.stderr.includes('想定外の異常')) return BLOCK;
  if (result.status === 0 && result.stdout === '') return PASS;
  if (result.status === 0 && JSON.parse(result.stdout).hookSpecificOutput.permissionDecision === 'ask') return ASK;
  throw new Error('決めていない終わり方です: ' + result.status + ' ' + result.stdout + result.stderr);
}

// 1つの入力の判定が、期待のとおりかを見る試験を1つ足す。
function expectDecision(name, options, expected) {
  test(name + ' → ' + expected, () => assert.strictEqual(runGuard(options), expected, options.command));
}

module.exports = { BLOCK, ASK, PASS, expectDecision };
