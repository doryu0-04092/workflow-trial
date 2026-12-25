// 会話全体に掛ける、消す操作の守りの hook。
// 存在理由: AI が打つコマンドで、作業のフォルダやホーム、Git の記録、守りのファイルまで、
// まとめて消してしまう事故を防ぐ。また、手元の Docker のデータ（テスト用のデータベースなど）を
// 消す操作を、エージェントにはさせず、相談役のときはユーザーの確認を挟む。
//
// Claude Code は、Bash・PowerShell・Monitor を使う前に、このスクリプトを呼ぶ（PreToolUse）。
// 標準入力に JSON（tool_name、tool_input、サブエージェントの中なら agent_id）が渡される。
// 返し方は次のとおり。
//   終了コード 2: 止める（一括の削除、エージェントの Docker の消す操作、想定外の異常）
//   標準出力の JSON の "ask": 確認の画面を出す（相談役の Docker の消す操作）
//   何も出さず終了コード 0: 何も決めない（それ以外のコマンド）
// このスクリプトは、渡されたコマンドを実行しない。
// node が見つからない、時間切れなど、スクリプトの外の異常は、設定の onFailure: "block" で止める。
// わざと書き方を変えてすり抜ける形（別のシェルに文字列で渡すなど）までは防がない。

'use strict';

// 止める理由を標準エラーに書いて、終了コード 2 で終わる。
function block(reason) {
  console.error('止めました: ' + reason);
  process.exit(2);
}

// 捕まえていない例外などで node が終了コード 1 になると、onFailure の指定があっても
// 「失敗」の扱いになるだけで、理由が残らない。どんな異常でも理由を書いて終了コード 2 で終わるように、
// ほかの処理より先に受け皿を置く。
function failClosed(error) {
  const message = error && error.message ? error.message : String(error);
  block('hook の中で想定外の異常が起きました: ' + message);
}
process.on('uncaughtException', failClosed);
process.on('unhandledRejection', failClosed);

const BULK_REASON =
  'まとめて消す操作（ルート、ホーム、ドライブ、今のフォルダ、上のフォルダ、Git の記録、すべての指定）は、どの役も行いません';
const DOCKER_AGENT_REASON = 'Docker のデータなどを消す操作は、エージェントでは行いません';
const DOCKER_ASK_REASON =
  'Docker のデータなどを消す操作です（使っていないものの一括削除、データの保存場所の削除など）。消してよいか確認してください';

// 削除の命令の名前（小文字で比べる）。rm は Bash の命令で、PowerShell では Remove-Item の別名でもある。
const DELETE_COMMANDS = new Set(['rm', 'remove-item', 'ri', 'rd', 'rmdir', 'del', 'erase']);

// 命令の前に付けて、後ろの命令を動かすだけの言葉。これらは読み飛ばして、後ろの命令を見る。
// 値には、その言葉の指定のうち、後ろに値を1つ取るもの（sudo -u root の root など）を並べる。
// 並べた値も読み飛ばさないと、値を命令の名前と取り違える。
const WRAPPERS = new Map([
  ['sudo', new Set(['-u', '-g', '-h', '-p', '-C', '-D', '-R', '-T', '-U'])],
  ['command', new Set()],
  ['builtin', new Set()],
  ['exec', new Set(['-a'])],
  ['nohup', new Set()],
  ['time', new Set(['-f', '-o'])],
  ['env', new Set(['-u', '-C', '-S'])],
  ['xargs', new Set(['-I', '-n', '-P', '-d', '-L', '-s', '-a', '-E'])],
]);

// Docker で、後ろに prune を付けると使っていないものをまとめて消す対象の名前。
const PRUNE_TARGETS = new Set(['system', 'container', 'image', 'volume', 'network', 'builder', 'buildx']);

// コマンドの文を、命令ごとのかたまりに分ける。
// ; & | と改行で区切る（&& と || も、この2文字の繰り返しとして区切られる）。
// 引用符の中も区切るので、文字の中に区切りがあると、余分に分かれる（止める側に寄る）。
function splitSegments(command) {
  return command.split(/[;&|\n\r]+/);
}

// かたまりを、空白で語に分け、語の前後の引用符とかっこを外す。
function tokenize(segment) {
  return segment
    .split(/\s+/)
    .map((w) => w.replace(/^[\s"'`({]+|["'`)}]+$/g, ''))
    .filter((w) => w !== '');
}

// 命令の名前を取り出す。パス付き（/bin/rm）や .exe 付きでも、名前だけにして小文字にする。
function commandName(word) {
  const base = word.replace(/\\/g, '/').split('/').pop();
  return base.replace(/\.exe$/i, '').toLowerCase();
}

// 前に付く言葉（sudo など）、その言葉の指定（-u など）、環境変数の代入（A=b）を読み飛ばし、
// 命令の位置を返す。
function findCommandIndex(words) {
  let i = 0;
  while (i < words.length) {
    const w = words[i];
    if (/^[A-Za-z_][A-Za-z0-9_]*=/.test(w)) { i++; continue; }
    const valueFlags = WRAPPERS.get(commandName(w));
    if (valueFlags) {
      i++;
      while (i < words.length && words[i].startsWith('-')) {
        // 値を取る指定なら、その値も飛ばす（-u root）。-uroot のように続けて書いた形は、1語なので飛ばさない。
        i += valueFlags.has(words[i]) ? 2 : 1;
      }
      continue;
    }
    return i;
  }
  return -1;
}

// 削除の指定のうち、中身ごと（再帰で）消す指定があるかを調べる。
//   rm の短い指定: -r、-R、-rf、-fr など（rm の短い指定の文字だけでできていて、r か R を含むもの）
//   rm の長い指定: --recursive
//   PowerShell の指定: -Recurse と、それを短くした書き方（-r、-rec など。大文字と小文字を区別しない）。
//     -Recurse:$true のように : の後ろに値が付く形も、: の前で見る。
function isRecursiveFlag(word) {
  if (/^-[fiIrRdv]+$/.test(word) && /[rR]/.test(word)) return true;
  const lower = word.toLowerCase().split(':')[0];
  if (lower === '--recursive') return true;
  return lower.length >= 2 && '-recurse'.startsWith(lower);
}

// 消し先が、まとめて消してはいけない場所かを調べる。
// 区切りの \ を / にそろえ、後ろの /* や / を外してから、次のどれかなら危ないとする。
//   ルート（/）、ホーム（~、$HOME）、今のフォルダ（.）、上のフォルダ（..）、Git の記録（.git）、
//   すべての指定（*）、Windows のドライブ（C:\、/c/ など）
// 作業のフォルダの中の小さなフォルダ（dir や dir/*）は、ふつうの削除として通す。
function isDangerousTarget(word) {
  let t = word.replace(/\\/g, '/').toLowerCase();
  // ${HOME} の形をそろえる。語の後ろのかっこを外す処理（tokenize）で ${home になっていることもある。
  t = t.replace(/^\$\{([a-z_]+)\}?/, (_, name) => '$' + name);
  if (t === '*' || t === '.*') return true;
  // 後ろの "/*" と "/" を、なくなるまで外す（"./*" → "."、"/c/" → "/c"、"/" → ""）。
  let prev;
  do {
    prev = t;
    t = t.replace(/\/\*$/, '').replace(/\/+$/, '');
  } while (t !== prev);
  if (t === '') return true; // ルート
  if (/^[a-z]:$/.test(t) || /^\/[a-z]$/.test(t)) return true; // ドライブの全体
  const home = new Set(['~', '$home', '$env:userprofile', '%userprofile%']);
  if (home.has(t)) return true;
  const parts = t.split('/').filter((p) => p !== '');
  if (parts.length > 0 && parts.every((p) => p === '.' || p === '..')) return true; // 今と上のフォルダ
  if (parts.length > 0 && parts[parts.length - 1] === '.git') return true; // Git の記録
  return false;
}

// 1つのかたまりが、まとめて消す操作かを調べる。
function isBulkDelete(words, at) {
  if (!DELETE_COMMANDS.has(commandName(words[at]))) return false;
  const rest = words.slice(at + 1);
  if (!rest.some(isRecursiveFlag)) return false;
  // 指定（- で始まる語）でないものを、消し先とみなす。"--" は、指定の終わりの印なので外す。
  return rest.filter((w) => w !== '--' && !w.startsWith('-')).some(isDangerousTarget);
}

// 1つのかたまりが、Docker の消す操作かを調べる。
//   prune: system・container・image・volume・network・builder（buildx）の後ろの prune
//   volume rm（volume remove）
//   compose down に -v か --volumes を付けたもの（docker compose と docker-compose の両方）
function isDockerDelete(words, at) {
  const name = commandName(words[at]);
  if (name !== 'docker' && name !== 'docker-compose') return false;
  const rest = words.slice(at + 1);
  // 指定でない語だけを並べる（-H host のような値付きの指定の値も混ざるが、並びで見るので困らない）。
  const positionals = rest.filter((w) => !w.startsWith('-'));
  const flags = rest.filter((w) => w.startsWith('-')).map((w) => w.toLowerCase());
  for (let i = 1; i < positionals.length; i++) {
    const before = positionals[i - 1].toLowerCase();
    const here = positionals[i].toLowerCase();
    if (here === 'prune' && PRUNE_TARGETS.has(before)) return true;
    if (before === 'volume' && (here === 'rm' || here === 'remove')) return true;
  }
  const isCompose = name === 'docker-compose' || positionals.some((w) => w.toLowerCase() === 'compose');
  const isDown = positionals.some((w) => w.toLowerCase() === 'down');
  const removesVolumes = flags.some((f) => f === '-v' || f.split('=')[0] === '--volumes');
  return isCompose && isDown && removesVolumes;
}

// "ask" を返す。標準出力には、この JSON だけを出す。
function ask(permissionDecisionReason) {
  process.stdout.write(JSON.stringify({
    hookSpecificOutput: { hookEventName: 'PreToolUse', permissionDecision: 'ask', permissionDecisionReason },
  }));
}

// 入力を読み終えてから判定する。
function judge(text) {
  const parsed = JSON.parse(text);
  const toolName = parsed.tool_name;
  const toolInput = parsed.tool_input;
  if (typeof toolName !== 'string' || !toolInput) block('hook の入力を読めませんでした');
  if (toolName !== 'Bash' && toolName !== 'PowerShell' && toolName !== 'Monitor') return;

  const command = toolInput.command;
  if (typeof command !== 'string') block('hook の入力を読めませんでした');

  let docker = false;
  for (const segment of splitSegments(command)) {
    const words = tokenize(segment);
    const at = findCommandIndex(words);
    if (at < 0) continue;
    if (isBulkDelete(words, at)) block(BULK_REASON); // だれの操作でも止める
    if (isDockerDelete(words, at)) docker = true;
  }
  if (!docker) return; // 消す操作がなければ、何も決めない

  // agent_id は、サブエージェントの中で呼ばれたときだけ付く（今の Google Cloud の道具の守りと同じ見分け方）。
  if (parsed.agent_id) block(DOCKER_AGENT_REASON);
  ask(DOCKER_ASK_REASON);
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
