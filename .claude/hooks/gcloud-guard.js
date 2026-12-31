// 会話全体に掛ける、Google Cloud の道具（gcloud、bq、gsutil）の守りの hook。
// 存在理由: 一度ログインすると、AI が打った命令もユーザーの権限で動き、お金のかかるものを作る、
// 消す、だれでも使える設定にする、などができる。そのため、見るだけの操作のほかは、
// 実行の前に、ユーザーの確認の画面を出す。
// 道具の呼び出しと、ログインの情報のフォルダを読む操作を見る hook は、これだけである（各役の hook では見ない）。
// 役の操作かは、渡される agent_id で見分ける。なければ相談役の操作とみなすので、役を会話の本体として動かさない。
//
// Claude Code は、Bash・PowerShell・Read・Grep・Glob を使う前に、このスクリプトを呼ぶ（PreToolUse）。
// 標準入力に JSON（tool_name、tool_input、サブエージェントの中なら agent_id）が渡される。
// 返し方は次のとおり。
//   終了コード 2: 止める（ログインの情報のフォルダ、相談役でない役の呼び出し、想定外の異常）
//   標準出力の JSON の "allow": 確認なしで通す（見るだけの gcloud の操作と、責任者が前もって許可したものだけ）
//   標準出力の JSON の "ask": 確認の画面を出す（それ以外の道具の呼び出し）
//   何も出さず終了コード 0: 何も決めない（道具の呼び出しがないコマンド）
//
// 相談役の操作の分け方:
//   確認なしで通すもの: gcloud の見るだけの操作（一覧、詳しい中身、設定を見る）だけ。一覧は、下の READ_ONLY_COMMANDS にある。
//   確認の画面を出すもの: それ以外の gcloud の操作、見るだけと判断できないもの、bq と gsutil のすべての操作。
//   見るだけに数えないもの（確認の画面になる）:
//     鍵、通行証（ログインの代わりになる文字列）、通信の中身を表に出す操作、ログの中身を出す操作、Cloud Run の describe、
//     結果をファイルに書き出す操作、ほかのコマンドとつないだ形、--format など、下の一覧にない指定の付いた操作、
//     alpha・beta の付いた操作（部品の導入を求めることがあり、動きを確かめていないため）
//   前もって許可したもの: 上で確認の画面を出すと決まったもののうち、責任者がまとめて許可した一覧か登録と、一字一句同じコマンドは、
//     確認なしで通す。載せてよい操作と照らし合わせは loop-permit.js にある。照らし合わせに失敗したら、確認の画面を出す。
// 役の操作では、見るだけのものも含めて、道具の呼び出しをすべて止める。
// ログインの情報を保存するフォルダは、コマンドで名前を出す操作も、Read・Grep・Glob で指す操作も、相談役も含めて、だれの操作でも止める。
//
// このスクリプトは、渡されたコマンドを実行しない。
// node が見つからない、時間切れなど、スクリプトの外の異常は、設定の onFailure: "block" で止める。

'use strict';

// 止める理由を標準エラーに書いて、終了コード 2 で終わる。
function block(reason) {
  console.error('止めました: ' + reason);
  process.exit(2);
}

// 捕まえていない例外などで node が終了コード 1 になると、操作が通ってしまう。
// どんな異常でも終了コード 2 で終わるように、ほかの読み込みより先に受け皿を置く。
function failClosed(error) {
  const message = error && error.message ? error.message : String(error);
  block('hook の中で想定外の異常が起きました: ' + message);
}
process.on('uncaughtException', failClosed);
process.on('unhandledRejection', failClosed);

const { findCloudCall, mentionsCredentialFolder } = require('./gcloud-detect.js');

const FOLDER_REASON = 'gcloud がログインの情報を保存するフォルダは、どの役も読みません';

// ---------------------------------------------------------------
// 見るだけの操作の範囲（根拠: https://docs.cloud.google.com/sdk/gcloud/reference ）
// ---------------------------------------------------------------
// 動詞（list など）だけで決めると、ものの名前が list のとき（run deploy list）に取り違えるので、
// 「グループと動詞の並び」の全体で決める。ここにないものは、すべて確認の画面になる。
// 外しているもの（値や中身が表に出るため）: Cloud Run の describe、scheduler jobs describe、
// builds describe、secrets versions access、auth の print-…、logging read、config config-helper。
const READ_ONLY_COMMANDS = [
  'projects list', 'projects describe', 'projects get-iam-policy',
  'services list',
  'run services list', 'run services get-iam-policy', 'run jobs list', 'run jobs get-iam-policy',
  'run jobs executions list', 'run revisions list', 'run regions list',
  'sql instances list', 'sql instances describe', 'sql databases list', 'sql databases describe',
  'sql users list', 'sql operations list', 'sql operations describe',
  'sql backups list', 'sql backups describe', 'sql tiers list', 'sql flags list',
  'secrets list', 'secrets describe', 'secrets get-iam-policy',
  'secrets versions list', 'secrets versions describe',
  'scheduler jobs list',
  'artifacts repositories list', 'artifacts repositories describe',
  'artifacts repositories get-iam-policy', 'artifacts docker images list',
  'iam service-accounts list', 'iam service-accounts describe', 'iam service-accounts get-iam-policy',
  'iam service-accounts keys list', 'iam roles list', 'iam roles describe',
  'billing accounts list', 'billing accounts describe', 'billing projects describe',
  'billing budgets list', 'billing budgets describe',
  'builds list',
  'config list', 'config get', 'config get-value',
  'config configurations list', 'config configurations describe',
  'auth list', 'components list', 'version', 'help',
].map((text) => text.split(' '));

// 見るだけの操作で使ってよいオプション。値を取るものと、取らないもの。
// ここにないオプション（--format、--log-http、--flags-file、--access-token-file など）があれば、確認の画面になる。
const VALUE_FLAGS = new Set([
  '--project', '--region', '--regions', '--zone', '--zones', '--location', '--service', '--job',
  '--instance', '--platform', '--configuration', '--billing-account', '--organization', '--folder',
  '--filter', '--limit', '--page-size', '--sort-by', '--verbosity',
]);
const BOOL_FLAGS = new Set(['--global', '--uri', '--all', '--show-deleted', '--help', '-h', '--version', '-v']);

// --verbosity は、debug だと通信の中身が出るので、それ以外の値だけを通す。
const SAFE_VERBOSITY = new Set(['info', 'warning', 'error', 'critical', 'none']);

// 確認なしで通してよい、見るだけの1つの gcloud のコマンドかを調べる。
function isReadOnly(command) {
  // 限られた文字だけでできていること。これ以外（; & | $ ( ) { } ` " ' > < @ % \ 改行など）があれば、
  // ほかのコマンドのつなぎや置き換えがありうるので、通さない。
  if (!/^[A-Za-z0-9 \-=,./_:]+$/.test(command)) return false;

  const words = command.trim().split(/ +/);
  if (!/^gcloud(\.cmd|\.ps1)?$/i.test(words[0])) return false; // bq、gsutil、パス付き、前に付けた環境変数

  // オプションと、それ以外の語（グループ、動詞、ものの名前）に分ける。
  const positionals = [];
  const flags = new Set();
  for (let i = 1; i < words.length; i++) {
    const word = words[i];
    if (!word.startsWith('-')) {
      positionals.push(word);
      continue;
    }
    const eq = word.indexOf('=');
    const name = eq < 0 ? word : word.slice(0, eq);
    flags.add(name);
    if (BOOL_FLAGS.has(name) && eq < 0) continue;
    if (!VALUE_FLAGS.has(name)) return false;
    let value = eq < 0 ? words[++i] : word.slice(eq + 1);
    if (value === undefined || value === '' || (eq < 0 && value.startsWith('-'))) return false;
    if (name === '--verbosity' && !SAFE_VERBOSITY.has(value)) return false;
  }

  // gcloud --version のような、グループも動詞もない形。
  if (positionals.length === 0) return flags.has('--version') || flags.has('-v') || flags.has('--help');

  // 版の区分（alpha、beta）が付いたら、見るだけの操作でも確認の画面にする。未導入の部品は、使うと
  // 手元への導入を求めることがあり、その動きを公式で確かめていないので、判断できないものとして扱う。
  if (positionals[0] === 'alpha' || positionals[0] === 'beta') return false;
  return READ_ONLY_COMMANDS.some((path) => path.every((part, i) => positionals[i] === part));
}

// 責任者が前もって許可したコマンドか（許可なら、ここで1回分を使う）。
//   確認の画面を出すと決まったあとにだけ呼び、部品もここで初めて読み込む。部品を読み込めない、記録が壊れているなどの
//   どんな失敗でも、許可がないものとして扱う（ほかの判定を止めも変えもしないため、ここだけの受け皿で包む）。
function isPermitted(toolName, command) {
  try {
    return require('./loop-permit.js').usePermit(toolName, command) === true;
  } catch (e) {
    return false;
  }
}

// "allow" か "ask" を返す。標準出力には、この JSON だけを出す。
function decide(permissionDecision, permissionDecisionReason) {
  process.stdout.write(JSON.stringify({
    hookSpecificOutput: { hookEventName: 'PreToolUse', permissionDecision, permissionDecisionReason },
  }));
}

// Read・Grep・Glob が、ログインの情報のフォルダを指していないかを調べる。
// Grep の pattern は探す文字（資料にパスが書いてあることがある）なので、見ない。
function checkFileTool(toolName, toolInput) {
  const { file_path: filePath, path: dir, glob, pattern } = toolInput;
  const inner = toolName === 'Glob' ? pattern : glob;
  const targets = [filePath, dir, inner, dir && inner ? dir + '/' + inner : undefined];
  if (targets.some((t) => typeof t === 'string' && mentionsCredentialFolder(t))) block(FOLDER_REASON);
}

// 入力を読み終えてから判定する。
function judge(text) {
  const parsed = JSON.parse(text);
  const toolName = parsed.tool_name;
  const toolInput = parsed.tool_input;
  if (typeof toolName !== 'string' || !toolInput) block('hook の入力を読めませんでした');

  if (toolName === 'Read' || toolName === 'Grep' || toolName === 'Glob') {
    checkFileTool(toolName, toolInput);
    return;
  }
  if (toolName !== 'Bash' && toolName !== 'PowerShell' && toolName !== 'Monitor') return;

  const command = toolInput.command;
  if (typeof command !== 'string') block('hook の入力を読めませんでした');
  if (mentionsCredentialFolder(command)) block(FOLDER_REASON);
  if (!findCloudCall(command)) return; // 道具の呼び出しがなければ、何も決めない

  // agent_id は、サブエージェントの中で呼ばれたときだけ付く。道具を使うのは相談役だけ。
  if (parsed.agent_id) block('Google Cloud の道具を使うのは、相談役だけです');

  if (isReadOnly(command)) {
    decide('allow', 'gcloud の見るだけの操作です');
  } else if (isPermitted(toolName, command)) {
    decide('allow', '責任者が前もって許可した一覧か登録と、同じコマンドです');
  } else {
    decide('ask', 'Google Cloud の道具の操作です。見るだけと判断できないので、確認してください');
  }
}

let input = '';
// 入力が終わらないときも、止める側に倒す。
const timer = setTimeout(() => block('hook の入力が届きませんでした'), 10000);
process.stdin.on('error', failClosed);
process.stdin.on('data', (chunk) => { input += chunk; });
process.stdin.on('end', () => {
  clearTimeout(timer);
  try {
    judge(input);
  } catch (e) {
    failClosed(e);
  }
});
