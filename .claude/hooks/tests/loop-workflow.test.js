// 順番を回すプログラム（.claude/workflows/issue-loop.js）の試験（Issue の完了条件 11）。
// 存在理由: 6つの終わり方と、3つの始める場所で、決めた次の動きになることを、役を動かさずに確かめるため。
// 役の代わりに、決めた文を返す偽の部品（agent、parallel など）を渡して、プログラムの全体を動かす。

'use strict';

const test = require('node:test');
const assert = require('node:assert');
const fs = require('fs');
const path = require('path');
const { report } = require('./loop-repo.js');

const SOURCE = fs.readFileSync(path.join(__dirname, '..', '..', 'workflows', 'issue-loop.js'), 'utf8');

// 手順のプログラムは、動かす道具が、全体を非同期の関数の中身として動かす。同じ形にして読み込む。
//   AsyncFunction は、文字列から非同期の関数を作る部品（名前では呼べないので、関数の1つから取り出す）。
const AsyncFunction = Object.getPrototypeOf(async () => {}).constructor;
const program = new AsyncFunction('agent', 'parallel', 'phase', 'log', 'args', SOURCE.replace(/^export const meta/, 'const meta'));

const PLAN = { issue: 1, ticket: 'C:/repo/.git/agent-loop/1/ticket.json', maker: 'executor', start: 'make', round: 1, limit: 3, breaker: true };

// 役ごとの、よい報告。round は今の回。
const GOOD = {
  executor: (round) => report({ 回: round, 結果: '完了', 流すテスト: 'AppTest', 壊す役: '要る', 重大な欠陥: 'なし' }),
  'security-reviewer': (round) => report({ 回: round, 判定: '問題なし', 重大な欠陥: 'なし' }) + '安全の報告の本文',
  breaker: (round) => report({ 回: round, 失敗したテスト: 1, 重大な欠陥: 'なし' }) + '壊す役の報告の本文',
  verifier: (round) => report({ 回: round, 判定: '合格', 検索の判定: '該当なし', 重大な欠陥: 'なし' }),
};
const verdict = (value) => (round) => report({ 回: round, 判定: value, 検索の判定: '該当なし', 重大な欠陥: 'なし' }) + value + 'の報告の本文';

// プログラムを1回動かす。says は、役の種類 → 報告を作る関数（呼ばれた順に使う並びでもよい）。
//   戻り値: { result: プログラムの返したもの, calls: 動かした役と依頼文 }
async function runProgram(changes = {}, says = {}) {
  const calls = [];
  const used = {};
  let round = (changes.round || PLAN.round);
  const agent = async (text, options) => {
    const type = options.agentType;
    assert.deepStrictEqual(Object.keys(options).sort(), ['agentType', 'label', 'phase']); // モデルなどは指定しない
    calls.push({ type, text });
    const given = says[type] || GOOD[type];
    const say = Array.isArray(given) ? given[used[type] = (used[type] === undefined ? 0 : used[type] + 1)] : given;
    const said = say(round);
    if (type === 'verifier' && said !== null && said.includes('判定: 直し')) round += 1; // hook の記録の代わり
    return said;
  };
  // 本物と同じく、失敗したものは null にする。
  const parallel = (thunks) => Promise.all(thunks.map((thunk) => thunk().catch(() => null)));
  const result = await program(agent, parallel, () => {}, () => {}, { ...PLAN, ...changes });
  return { result, calls, order: calls.map((call) => call.type) };
}

test('完了条件11: 検証役が合格と書いたら、作る・確かめる・検証するの順に動いて終わり、受け付けたとは言い切らない', async () => {
  const { result, calls, order } = await runProgram();
  assert.strictEqual(result.outcome, '合格の報告');
  assert.strictEqual(result.reason, '検証役が合格と書いた。受け付けたかは、loop-cli.js の status で確かめる');
  assert.deepStrictEqual(order, ['executor', 'security-reviewer', 'breaker', 'verifier']);
  // 確かめる役の報告は、手を加えずに検証役に渡す。
  assert.ok(calls[3].text.includes(GOOD['security-reviewer'](1)));
  assert.ok(calls[3].text.includes(GOOD.breaker(1)));
  // どの役にも、依頼票と案内を最初に読むように頼む。
  for (const { text } of calls) assert.ok(text.includes(PLAN.ticket) && text.includes('C:/repo/.git/agent-loop/1/now.json'));
});

test('完了条件11: 壊す役が要らなければ、動かさない', async () => {
  const executor = (round) => GOOD.executor(round).replace('壊す役: 要る', '壊す役: 要らない');
  assert.deepStrictEqual((await runProgram({}, { executor })).order, ['executor', 'security-reviewer', 'verifier']);
});

test('完了条件11: 直しなら、検証役の報告を渡して作る役に戻す', async () => {
  const { result, calls, order } = await runProgram({}, { verifier: [verdict('直し'), GOOD.verifier] });
  assert.strictEqual(result.outcome, '合格の報告');
  assert.strictEqual(result.round, 2);
  assert.deepStrictEqual(order, [...Array(2)].flatMap(() => ['executor', 'security-reviewer', 'breaker', 'verifier']));
  assert.ok(calls[4].text.includes('直しの報告の本文'));
});

test('完了条件11: 判断が必要なら、止まって理由と報告を返す', async () => {
  const { result, order } = await runProgram({}, { verifier: verdict('判断が必要') });
  assert.strictEqual(result.outcome, '判断が必要');
  assert.strictEqual(order.length, 4);
  assert.deepStrictEqual(result.reports.map((r) => r.role), ['セキュリティ確認役', '壊す役', '検証役']);
});

test('完了条件11: 直しが続けば、回数の上限で止まる', async () => {
  const { result, order } = await runProgram({}, { verifier: verdict('直し') });
  assert.strictEqual(result.outcome, '回数の上限');
  assert.strictEqual(order.filter((type) => type === 'verifier').length, 3);
  // 途中の回から始めたときは、残りの回数だけ回る。
  assert.strictEqual((await runProgram({ round: 3 }, { verifier: verdict('直し') })).order.length, 4);
  // 記録の上限が大きくても、プログラムの側の上限で止まる。
  const many = await runProgram({ limit: 1000 }, { verifier: verdict('直し') });
  assert.strictEqual(many.result.outcome, '回数の上限');
  assert.strictEqual(many.order.filter((type) => type === 'verifier').length, 10);
});

test('完了条件11: 作る役が途中で止めたら、ほかの役を動かさずに止まる', async () => {
  const executor = (round) => report({ 回: round, 結果: '途中で止めた', 重大な欠陥: 'なし' });
  const { result, order } = await runProgram({}, { executor });
  assert.strictEqual(result.outcome, '途中で止めた');
  assert.deepStrictEqual(order, ['executor']);
});

test('完了条件11: 役の結果が返らない、行が読めない、回が合わないときは、役の失敗として止まる', async () => {
  for (const type of Object.keys(GOOD)) {
    const failures = {
      返らない: () => null,
      行がない: () => '報告です。',
      行が囲みの中: (round) => '```\n' + GOOD[type](round) + '\n```',
      行が2つ: (round) => GOOD[type](round) + '\n重大な欠陥: なし\n',
      回が合わない: (round) => GOOD[type](round + 1),
      例外: () => { throw new Error('x'); },
    };
    for (const [name, say] of Object.entries(failures)) {
      // 並べて動かさない役の例外は、プログラムの全体の失敗になる（動かす道具が、失敗として伝える）。
      const isAlone = type === 'executor' || type === 'verifier';
      if (name === '例外' && isAlone) {
        await assert.rejects(runProgram({}, { [type]: say }));
        continue;
      }
      const { result, order } = await runProgram({}, { [type]: say });
      assert.strictEqual(result.outcome, '役の失敗', type + ' ' + name);
      if (type !== 'verifier') assert.ok(!order.includes('verifier'), type + ' ' + name);
    }
  }
});

test('完了条件11: 3つの始める場所', async () => {
  assert.deepStrictEqual((await runProgram({ start: 'check' })).order, ['security-reviewer', 'breaker', 'verifier']);
  assert.deepStrictEqual((await runProgram({ start: 'check', breaker: false })).order, ['security-reviewer', 'verifier']);
  const resumed = await runProgram({ start: 'verify', round: 2 });
  assert.deepStrictEqual(resumed.order, ['verifier']);
  assert.match(resumed.calls[0].text, /案内の「報告」にあるファイル/);
  // 検証から始めて「直し」になったら、作る役から回る。
  const again = await runProgram({ start: 'verify' }, { verifier: [verdict('直し'), GOOD.verifier] });
  assert.deepStrictEqual(again.order, ['verifier', 'executor', 'security-reviewer', 'breaker', 'verifier']);
});

test('完了条件11: 作る役を並べたときは、最後にコミットする役を1体動かし、2周目は1体だけにする', async () => {
  const part = (round) => report({ 回: round, 結果: '完了', 重大な欠陥: 'なし' }) + '担当の報告の本文';
  const { result, calls, order } = await runProgram({ tasks: ['画面', '計算'] }, {
    executor: [part, part, GOOD.executor, GOOD.executor], verifier: [verdict('直し'), GOOD.verifier],
  });
  assert.strictEqual(result.outcome, '合格の報告');
  assert.deepStrictEqual(order.slice(0, 4), ['executor', 'executor', 'executor', 'security-reviewer']);
  assert.ok(calls[0].text.includes('画面') && calls[0].text.includes('コミットはしません') && !calls[0].text.includes('流すテスト:'));
  assert.ok(calls[2].text.includes('担当の報告の本文') && calls[2].text.includes('流すテスト:'));
  assert.strictEqual(order.filter((type) => type === 'executor').length, 4);
});

test('完了条件11: 渡すものが足りないか、形が違えば、役を動かさずに失敗する', async () => {
  for (const changes of [{ ticket: undefined }, { maker: 'verifier' }, { start: 'end' }, { round: 0 }, { start: 'check', breaker: undefined }, { tasks: [''] }]) {
    await assert.rejects(runProgram(changes), /渡すものが足りない/);
  }
});

test('完了条件11: 手順のプログラムの決まり（meta で始める、使えない部品を使わない、モデルを指定しない）を守っている', () => {
  assert.ok(SOURCE.startsWith('export const meta = {'));
  assert.doesNotMatch(SOURCE, /Date\.now|Math\.random|new Date|require\(|\bimport\b|model:|effort:/);
});
