export const meta = {
  name: 'issue-loop',
  description: '1つの Issue について、作る役、確かめる役、検証役を決めた順番で動かし、合格の報告か、相談役に戻すところまで繰り返す',
  phases: [
    { title: '作る', detail: '作る役が作業してコミットする' },
    { title: '確かめる', detail: 'セキュリティ確認役と、要るときは壊す役が確かめる' },
    { title: '検証する', detail: '検証役が完了条件で判定する' },
  ],
}

// 役割: 順番を回す手順のプログラム。会話の本体が、手順のプログラムを動かす道具で起動する。
// 存在理由: 「次にだれを動かすか」を、会話の本体の判断ではなく、決めた順番にするため。
//   ここはファイルもコマンドも扱えないので、決めるのは順番だけ。結果の記録、回数、合格を受け付けるかは、
//   hook（.claude/hooks/ の loop-gate.js と loop-finish.js）が決める。役のモデルは指定しない（役の定義で固定しているため）。
//
// 渡すもの（args。相談役の loop-cli.js の status が、このとおりの形で出す）:
//   issue: Issue の番号、ticket: 依頼票の場所、maker: 作る役の種類、round: 今の回、limit: 回数の上限、
//   start: 始める場所（make 作る、check 確かめる、verify 検証する）、breaker: 壊す役が要るか（check から始めるときに使う）
//   tasks: （なくてもよい）最初の回だけ、作る役を並べて動かすときの、1人ずつの担当の説明
// 返すもの: { outcome: 合格の報告・判断が必要・回数の上限・途中で止めた・役の失敗 のどれか, round, reason, reports }
//   「合格の報告」は、検証役が合格と書いたことだけを表す。受け付けたかは、loop-cli.js の status で確かめる。

// 1回の起動で回す周の上限。回数の上限は hook の記録で守られるが、記録が進まないまま繰り返すことがないように、ここにも置く。
const MAX_TURNS = 10

const SERIOUS_TEXT = '「重大な欠陥」は、秘密や個人情報が漏れる・権限のない人が操作できる、データが消える・壊れる・勝手に公開される・費用が出る、'
  + '主な機能が動かない・作業が止まる、のどれか。担当の外でも報告する。案内の「責任者の許可」にあるものは、「なし」と書き、本文で触れる。'

// 報告の文から、「名前: 値」の行の値を1つ取り出す。ないか、2つ以上あれば null。
//   コードの囲みの中と、引用（>）の行は数えない（hook の読み方と同じ）。
function lineValue(report, name) {
  const found = []
  let fence = null
  for (const line of report.split(/\r?\n/)) {
    const mark = /^ {0,3}(`{3,}|~{3,})/.exec(line)
    if (mark !== null) {
      if (fence === null) fence = mark[1]
      else if (mark[1].startsWith(fence)) fence = null
    } else if (fence === null && line.startsWith(name + ': ')) {
      found.push(line.slice(name.length + 2).trim())
    }
  }
  return found.length === 1 ? found[0] : null
}

// 役の報告を確かめる。使えれば null、使えなければ理由を返す。
//   wanted: 名前 → 書ける値の並び。round: 今の回。
function reportProblem(role, report, round, wanted) {
  if (typeof report !== 'string' || report === '') return role + 'の結果が返らなかった'
  const written = lineValue(report, '回')
  if (written !== String(round)) return role + 'の「回:」が、今の回（' + round + '）と合わない（' + (written === null ? '行がない' : written) + '）'
  for (const [name, values] of Object.entries(wanted)) {
    if (!values.includes(lineValue(report, name))) return role + 'の報告の「' + name + ':」の行が読めない'
  }
  return null
}

// 検証役の報告のあとの、次の動きを決める。
//   戻り値: { again: true }（作り直す）か、{ outcome, reason }（終わる）。
function afterVerdict(report, round, limit) {
  const verdict = lineValue(report, '判定')
  // 合格を受け付けるかは hook が決める。ここからは記録が見えないので、受け付けたとは言い切らない。
  if (verdict === '合格') return { outcome: '合格の報告', reason: '検証役が合格と書いた。受け付けたかは、loop-cli.js の status で確かめる' }
  if (verdict === '判断が必要') return { outcome: '判断が必要', reason: '検証役が、責任者の判断が必要とした' }
  if (round >= limit) return { outcome: '回数の上限', reason: '合格にならなかった回数が、上限（' + limit + '回）に達した' }
  return { again: true }
}

// 渡されたものを確かめる。足りなければ、理由を持った例外を投げる。
function readArgs(given) {
  const plan = typeof given === 'string' ? JSON.parse(given) : given
  const wrong = []
  const check = (ok, name) => { if (!ok) wrong.push(name) }
  const isCount = (value) => Number.isInteger(value) && value > 0
  check(plan && isCount(plan.issue), 'issue')
  check(plan && typeof plan.ticket === 'string' && /[\\/]ticket\.json$/.test(plan.ticket), 'ticket')
  check(plan && ['executor', 'guard-editor'].includes(plan.maker), 'maker')
  check(plan && ['make', 'check', 'verify'].includes(plan.start), 'start')
  check(plan && isCount(plan.round), 'round')
  check(plan && isCount(plan.limit), 'limit')
  check(plan && (plan.start !== 'check' || typeof plan.breaker === 'boolean'), 'breaker')
  check(plan && (plan.tasks === undefined || (Array.isArray(plan.tasks) && plan.tasks.every((task) => typeof task === 'string' && task !== ''))), 'tasks')
  if (wrong.length > 0) throw new Error('渡すものが足りないか、形が違います: ' + wrong.join('、'))
  return plan
}

// ---------------------------------------------------------------
// 役への依頼文
// ---------------------------------------------------------------

// どの役にも書く、初めの部分と、報告の行の部分をつなぐ。body は役ごとの中身、lines は報告の行の説明。
function prompt(plan, body, lines) {
  return [
    '#' + plan.issue + ' の作業を頼みます。',
    '',
    '最初に、次の2つを Read で、この順に開いてください。開かないと、書く操作ができず、報告も結果に数えられません。',
    '1. 依頼票: ' + plan.ticket,
    '2. 今の回などの案内: ' + plan.ticket.replace(/ticket\.json$/, 'now.json'),
    '依頼票を開く操作が止められたら、ほかのことはせずに、返った文面をそのまま報告して終わってください。',
    '作業フォルダは、依頼票の folder です。',
    '',
    ...body,
    '',
    '報告には、次の行を、行の頭から1つずつ書いてください（コードの囲みや引用の中には入れない。値の後ろに説明を付けない）。',
    '- 回: 案内の「回」の数',
    ...lines.map((line) => '- ' + line),
    SERIOUS_TEXT,
  ].join('\n')
}

const SERIOUS_LINE = '重大な欠陥: なし、または、重大な欠陥: あり'
const RESULT_LINE = '結果: 完了、または、結果: 途中で止めた'

function makerPrompt(plan, { feedback, task, reports }) {
  const body = ['依頼票の conditions（完了条件）を満たすように作り、コミットしてください。直してよいのは、files にあるファイルだけです。プッシュはしません。']
  if (feedback) {
    body.push('前の回の検証役の報告を、手を加えずに渡します。直すところを直してください。', '', '--- 検証役の報告 ---', feedback, '--- ここまで ---')
  } else {
    body.push('案内の「報告」に検証役の報告があれば、そのファイルを読んで、直すところを直してください。')
  }
  if (task) body.push('', 'ほかの作る役と同時に動きます。あなたの担当は次のものだけで、コミットはしません。', task)
  if (reports) {
    body.push('', '分担した作る役の作業が終わっています。中身を確かめて、作業ごとに分けてコミットしてください。', ...reports.map((text, n) => '--- 担当 ' + (n + 1) + ' の報告 ---\n' + text), '--- ここまで ---')
  }
  const commitLines = [
    '流すテスト: 手元で流すテストのクラス名を , でつないだもの（空白を入れない。画面のプログラムの単体のテストは js。なければ なし）',
    '壊す役: 要る、または、壊す役: 要らない（本番のコードの変更が、なしか、移動だけなら、要らない）',
  ]
  return prompt(plan, body, [RESULT_LINE, ...(task ? [] : commitLines), SERIOUS_LINE])
}

function securityPrompt(plan) {
  return prompt(plan, [
    'セキュリティ確認役として、案内の「差分を見る元のコミット」から「今のコミット」までの差分の全体と、その間のすべてのコミットメッセージを見てください。',
    '見る項目は、依頼票の securityItems です。守る動きを確かめるテストが抜けていないかも見て、検証役に伝えてください。',
    '案内の「検索」に当たったものがあれば、1つずつ場所を見て、出してよいものかを判断してください。当たった文字そのものは、報告に写さないでください。',
  ], ['判定: 問題なし、判定: 問題あり、判定: 要確認 のどれか', SERIOUS_LINE])
}

function breakerPrompt(plan) {
  return prompt(plan, [
    '壊す役として、案内の「差分を見る元のコミット」から「今のコミット」までの、本番のコードの差分の全体について、壊れる入力と手順を探し、テストを書いて流してください。',
  ], ['失敗したテスト: 本当に失敗したテストの数（なければ 0）', SERIOUS_LINE])
}

function verifierPrompt(plan, reports) {
  const given = reports === null
    ? ['ほかの確認役の報告は、案内の「報告」にあるファイルを読んでください。']
    : ['ほかの確認役の報告を、手を加えずに渡します。', ...reports.flatMap(({ role, text }) => ['', '--- ' + role + 'の報告 ---', text]), '--- ここまで ---']
  return prompt(plan, [
    '検証役として、依頼票の conditions（完了条件）を1つずつ判定してください。手元の CI と検索の結果は、案内にあります。',
    '本番のコードの変更が移動だけのとき（案内の「壊す役」の moveOnly が true）は、テストの数と確かめる中身が変わっていないことと、クラスの名前が保存されるデータに入らないことも見てください。',
    '検索に当たったものは、セキュリティ確認役の見立てを確かめ、間違いなく問題のないものだけを「すべて問題なし」とします。当たった文字そのものは、報告に写さないでください。',
    ...given,
  ], [
    '判定: 合格、判定: 直し、判定: 判断が必要 のどれか',
    '検索の判定: 該当なし、検索の判定: すべて問題なし、検索の判定: 責任者に聞く のどれか',
    SERIOUS_LINE,
  ])
}

// ---------------------------------------------------------------
// 順番
// ---------------------------------------------------------------

const YES_NO = ['なし', 'あり']

async function runLoop(plan) {
  let { round, start } = plan
  let needsBreaker = plan.breaker === true
  let feedback = ''
  let reports = [] // この回の、確かめる役の報告
  const end = (outcome, reason, extra = []) => ({ outcome, round, reason, reports: [...reports, ...extra] })

  // 作る役を1体動かす。戻り値は { text: 報告 } か、終わるときは { ended: 返すもの }。
  const make = async (label, text, wanted) => {
    const report = await agent(text, { agentType: plan.maker, label, phase: '作る' })
    const kept = [{ role: label, text: report }]
    const problem = reportProblem(label, report, round, { 結果: ['完了', '途中で止めた'], 重大な欠陥: YES_NO })
    if (problem !== null) return { ended: end('役の失敗', problem, kept) }
    if (lineValue(report, '結果') === '途中で止めた') return { ended: end('途中で止めた', label + 'が途中で止めた', kept) }
    const missing = reportProblem(label, report, round, wanted)
    return missing === null ? { text: report } : { ended: end('役の失敗', missing, kept) }
  }

  for (let turn = 1; turn <= MAX_TURNS; turn++) {
    let isResumed = false // 検証役から始めたか（ほかの役の報告を、ここでは持っていない）
    if (start === 'make') {
      phase('作る')
      reports = []
      let parts = null
      if (turn === 1 && plan.tasks && plan.tasks.length > 0) {
        const made = await parallel(plan.tasks.map((task, n) => () => make('作る役' + (n + 1), makerPrompt(plan, { task }), {})))
        const broken = made.find((one) => one === null || one.ended)
        if (broken !== undefined) return broken === null ? end('役の失敗', '並べて動かした作る役の結果が返らなかった') : broken.ended
        parts = made.map((one) => one.text)
      }
      // 壊す役の行は、コミットした作る役だけが書く。ないときは、コミットしていないとみなす。
      const made = await make('作る役', makerPrompt(plan, { feedback, reports: parts }), { 壊す役: ['要る', '要らない'] })
      if (made.ended) return made.ended
      needsBreaker = lineValue(made.text, '壊す役') === '要る'
    }

    if (start !== 'verify') {
      phase('確かめる')
      const roles = [{ role: 'セキュリティ確認役', type: 'security-reviewer', text: securityPrompt(plan), wanted: { 判定: ['問題なし', '問題あり', '要確認'], 重大な欠陥: YES_NO } }]
      if (needsBreaker) roles.push({ role: '壊す役', type: 'breaker', text: breakerPrompt(plan), wanted: { 重大な欠陥: YES_NO } })
      const texts = await parallel(roles.map(({ role, type, text }) => () => agent(text, { agentType: type, label: role, phase: '確かめる' })))
      reports = roles.map(({ role }, n) => ({ role, text: texts[n] }))
      for (const [n, { role, wanted }] of roles.entries()) {
        const problem = reportProblem(role, texts[n], round, wanted)
          || (role === '壊す役' && !/^\d+$/.test(lineValue(texts[n], '失敗したテスト') || '') ? '壊す役の報告の「失敗したテスト:」の行が読めない' : null)
        if (problem !== null) return end('役の失敗', problem)
      }
    } else {
      isResumed = true
    }

    phase('検証する')
    const verdict = await agent(verifierPrompt(plan, isResumed ? null : reports), { agentType: 'verifier', label: '検証役', phase: '検証する' })
    const kept = [{ role: '検証役', text: verdict }]
    const problem = reportProblem('検証役', verdict, round, {
      判定: ['合格', '直し', '判断が必要'], 検索の判定: ['該当なし', 'すべて問題なし', '責任者に聞く'], 重大な欠陥: YES_NO,
    })
    if (problem !== null) return end('役の失敗', problem, kept)
    const next = afterVerdict(verdict, round, plan.limit)
    if (!next.again) return end(next.outcome, next.reason, kept)

    log('#' + plan.issue + ' の ' + round + ' 回目は「直し」。作る役に戻す')
    feedback = verdict
    round += 1
    start = 'make'
  }
  return end('回数の上限', '1回の起動で回す周の上限（' + MAX_TURNS + '周）に達した')
}

return await runLoop(readArgs(args))
