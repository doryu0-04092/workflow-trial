// 役の確かめを順番に回す仕組みの、役が終わるときの hook（SubagentStop）。
// 存在理由: 役の報告に、決まった形の判定の行があることと、検証役の合格が条件を満たすことを、機械で確かめて記録するため。
//   行がない報告や、条件を満たさない合格を、そのまま次に渡さない。
//
// 標準入力に JSON（agent_id、agent_type、last_assistant_message など）が渡される。返し方は次のとおり。
//   何も出さず終了コード 0: 役を終わらせる
//   標準出力の {"decision":"block","reason":…}: 理由を示して、役を続けさせる（報告を書き直させる）
//   終了コード 2: 想定の外の異常。役を終わらせず、結果も記録しない（結果がなければ、合格にならない）
// 依頼票を読んでいない役（別の頼みごと）と、種類のない終わり（内部の動き）には、何もしない。
// 続けさせるのは3回まで。それでも直らなければ終わらせ、「使えない」結果として記録する。
//   Claude Code の側にも、続けさせる回数の上限があるため、自分の記録で数えて、先に終わらせる。
// この hook そのものが動かなかったとき（node が見つからない、時間切れなど）は、役が終わるのを止められない。
//   設定の onFailure: "block" は、SubagentStop では効かないため（公式の資料: https://code.claude.com/docs/en/hooks ）。
//   そのときも、報告が記録されないので、その役の結果はないままになり、合格にはならない（外に出す前に loop-gate.js が止める）。

'use strict';

const path = require('path');

// どんな異常でも、理由を書いて終了コード 2 で終わるようにする。ほかの部品の読み込みに失敗したときも効くように、先に置く。
function failClosed(error) {
  console.error('止めました: 報告の確かめの中で想定外の異常が起きました: ' + (error && error.message ? error.message : String(error)));
  process.exit(2);
}
process.on('uncaughtException', failClosed);
process.on('unhandledRejection', failClosed);

const fs = require('fs');
const { factsOf } = require('./loop-diff.js');
const {
  fingerprint, addRecord, roleOf, openBinding, finishBinding, loadIssue, addToIssue, readTestLine,
  lackingForPass, lackingForClean,
} = require('./loop-store.js');
const { compareSnapshot, newTests } = require('./loop-snapshot.js');
const { startRun } = require('./loop-ci.js');

// 続けさせる回数の上限。
const MAX_RETRIES = 3;

// ---------------------------------------------------------------
// 報告の行
// ---------------------------------------------------------------

// 行の名前と、書ける値。値が null のものは、下の readLines で別に確かめる。
const CHOICES = {
  回: null,
  結果: ['完了', '途中で止めた'],
  流すテスト: null,
  壊す役: ['要る', '要らない'],
  重大な欠陥: ['なし', 'あり'],
  失敗したテスト: null,
};
const VERDICTS = {
  security: ['問題なし', '問題あり', '要確認'],
  verifier: ['合格', '直し', '判断が必要'],
};
const SEARCH_VERDICTS = ['該当なし', 'すべて問題なし', '責任者に聞く'];

// 報告の文から、「名前: 値」の行を集める（名前 → 値の並び）。
//   コードの囲み（``` か ~~~）の中と、引用（>）の行は数えない。例や、ほかの役の報告の写しを、判定と取り違えないため。
function collectLines(message) {
  const found = new Map();
  let fence = null;
  for (const line of message.split(/\r?\n/)) {
    const mark = /^ {0,3}(`{3,}|~{3,})/.exec(line);
    if (mark !== null) {
      if (fence === null) fence = mark[1];
      // 囲みを閉じるのは、同じ記号で、同じか長いもの。
      else if (mark[1].startsWith(fence)) fence = null;
      continue;
    }
    const named = fence === null ? /^([^\s:>]+): (.*?)\s*$/.exec(line) : null;
    if (named !== null) found.set(named[1], [...(found.get(named[1]) || []), named[2]]);
  }
  return found;
}

// 役の報告から、決まった行を読む。戻り値は { values: 名前 → 値, problems: 直すところの文の並び }。
//   required: なければならない行。optional: なくてもよいが、あれば形を確かめる行。choices: 名前 → 書ける値。
function readLines(message, required, optional, choices) {
  const found = collectLines(message);
  const values = {};
  const problems = [];
  const formOf = (name) => name + ': ' + (choices[name] ? choices[name].join(' | ')
    : { 流すテスト: 'なし、またはクラス名を , でつないだもの（空白は入れない）' }[name] || '数');
  for (const name of [...required, ...optional]) {
    const given = found.get(name) || [];
    if (given.length === 0 && optional.includes(name)) continue;
    const [value] = given;
    const isGood = given.length === 1 && (choices[name] ? choices[name].includes(value)
      : name === '流すテスト' ? readTestLine(value) !== null : /^\d{1,6}$/.test(value));
    if (isGood) values[name] = value;
    else problems.push((given.length === 0 ? '行がない' : given.length > 1 ? '同じ行が2つ以上ある' : '値の形が違う') + '。正しい形は「' + formOf(name) + '」');
  }
  return { values, problems };
}

// ---------------------------------------------------------------
// 役ごとの確かめ
// ---------------------------------------------------------------

// 報告を読んで、記録する中身と、直すところを返す。
function readReport(role, message, binding, facts) {
  // 作る役のうち、コミットをしていないものは、3行だけでよい（作る役を並べたときの、コミット役のほかの役）。
  const hasNewCommit = facts.commit !== binding.commit;
  const extra = ['流すテスト', '壊す役'];
  const [required, optional] = {
    maker: [['回', '結果', ...(hasNewCommit ? extra : []), '重大な欠陥'], hasNewCommit ? [] : extra],
    security: [['回', '判定', '重大な欠陥'], []],
    breaker: [['回', '失敗したテスト', '重大な欠陥'], []],
    verifier: [['回', '判定', '検索の判定', '重大な欠陥'], []],
  }[role];
  const { values, problems } = readLines(message, required, optional, { ...CHOICES, 判定: VERDICTS[role], 検索の判定: SEARCH_VERDICTS });
  if (values.回 !== undefined && Number(values.回) !== binding.round) problems.push('「回:」が、今の回（' + binding.round + '）と違う');
  const data = { serious: values.重大な欠陥 === 'あり' };
  if (role === 'maker') {
    data.verdict = values.結果;
    if (values.流すテスト !== undefined) data.testsToRun = readTestLine(values.流すテスト);
    const answer = facts.breaker.needed ? '要る' : '要らない';
    if (values.壊す役 !== undefined && values.壊す役 !== answer) {
      problems.push('「壊す役:」が、差分から求めた答えと違う。正しくは「壊す役: ' + answer + '」（' + facts.breaker.reason + '）');
    }
    if (facts.branch !== binding.branch) problems.push('作業フォルダが、依頼票の枝（' + binding.branch + '）にいない');
  }
  if (role === 'security') data.verdict = values.判定;
  if (role === 'breaker') data.failedTests = Number(values.失敗したテスト);
  if (role === 'verifier') Object.assign(data, { verdict: values.判定, search: values.検索の判定 });
  return { data, problems, hasNewCommit };
}

// 検証役の合格に欠けているものを、理由の並びで返す。
function lackingForVerdict(state, binding, facts, data) {
  if (state.ticketId !== binding.ticket || state.base !== binding.base) return ['確かめている間に、依頼票か比べる元が変わった'];
  return [...lackingForPass(state, facts, data), ...lackingForClean(state, binding.folder)];
}

// 壊す役の前後を比べ、書いたテストの写しを記録に残す。戻り値は { mismatch: 食い違いの並び, tests: 写しの一覧 }。
function compareBreaker(state, binding) {
  const before = state.ofKind('snapshots').find((r) => r.data.binding === binding.id);
  if (before === undefined) throw new Error('壊す役が動く前の控えがありません');
  const { snapshot } = before.data;
  const mismatch = compareSnapshot(state, binding.folder, snapshot);
  const tests = newTests(binding.folder, snapshot).map((file, n) => {
    const content = fs.readFileSync(path.join(binding.folder, file));
    const copy = 'breaker-tests/' + binding.id + '/' + (n + 1) + '.txt';
    addRecord(state.dir, copy, content);
    return { file, copy, hash: fingerprint(content) };
  });
  return { mismatch, tests };
}

// ---------------------------------------------------------------
// 判定
// ---------------------------------------------------------------

// 役を続けさせる返事を出す。標準出力には、この JSON だけを出す。
function continueRole(reason) {
  process.stdout.write(JSON.stringify({ decision: 'block', reason }));
}

function judge(input) {
  const { agent_id: agentId, agent_type: agentType, last_assistant_message: message } = input;
  const role = agentId && agentType ? roleOf(agentType) : null;
  if (role === null) return;
  const binding = openBinding(agentId);
  if (binding === null) return; // 依頼票を読んでいない役。結果に数えない
  const state = loadIssue(binding.issue);
  const facts = factsOf(binding.folder, binding.base);

  const { data, problems, hasNewCommit } = readReport(role, typeof message === 'string' ? message : '', binding, facts);
  // 確かめる役が見ている間にコミットが変わったら、書き直しても直らないので、使えない結果にする。
  const isMoved = role !== 'maker' && (hasNewCommit || facts.branch !== binding.branch);
  if (!isMoved && role === 'verifier' && problems.length === 0 && data.verdict === '合格') {
    const lacking = lackingForVerdict(state, binding, facts, data);
    if (lacking.length > 0) problems.push('合格の条件が欠けている。「判定: 合格」のほかの判定を書いてください: ' + lacking.join('。'));
  }

  const retries = state.ofKind('retries').filter((r) => r.data.binding === binding.id).length;
  if (!isMoved && problems.length > 0 && retries < MAX_RETRIES) {
    addToIssue(state.issue, 'retries', { binding: binding.id });
    continueRole('報告を、次のとおりに直して、報告の全体をもう一度書いてください（行の頭から、1つずつ）。\n'
      + problems.map((problem) => '- ' + problem).join('\n'));
    return;
  }

  const isUsable = !isMoved && problems.length === 0;
  addToIssue(state.issue, 'reports', {
    role, agentType, round: binding.round, ticket: binding.ticket, base: binding.base,
    commit: role === 'maker' ? facts.commit : binding.commit,
    usable: isUsable,
    ...(isUsable ? {} : { reason: isMoved ? '確かめている間に、コミットか枝が変わった' : problems.join('。') }),
    ...data,
    ...(role === 'breaker' ? compareBreaker(state, binding) : {}),
    message: isUsable ? message : undefined,
  }, binding.round + '-' + role + '-' + facts.commit.slice(0, 12));
  finishBinding(agentId, binding);

  if (role === 'maker' && isUsable && hasNewCommit) {
    try {
      startRun(loadIssue(state.issue), facts);
    } catch (e) {
      // 結果はもう記録した。始められなかった手元の CI は、確かめる役の入口がもう一度始める。
    }
  }
}

let text = '';
process.stdin.on('error', failClosed);
process.stdin.on('data', (chunk) => { text += chunk; });
process.stdin.on('end', () => {
  try {
    judge(JSON.parse(text));
  } catch (e) {
    failClosed(e);
  }
});
