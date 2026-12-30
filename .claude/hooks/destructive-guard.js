// 会話全体に掛ける、破壊的な操作の守りの hook。
// 存在理由: AI が打つコマンドで、作業のフォルダやホーム、Git の記録、守りのファイルまで、
// まとめて消してしまう事故や、ディスクを壊す事故を防ぐ。また、取り返しのつかない操作
// （手元の Docker のデータを消す、作ったものを外に公開する、まだコミットしていない変更を捨てる、
// Git の枝・印・操作の履歴を消す、GitHub 側の枝を強制で書き換える、データベースの表を消す、
// 探す道具で見つけたものを消す）を、エージェントにはさせず、相談役のときはユーザーの確認を挟む。
// GitHub の道具（gh）は、危ない操作を並べるのではなく、通す操作を並べる。並べたもののほかは、
// エージェントでは止め、相談役では確認の画面を出す（新しい操作が増えても、止める側に倒れるようにするため）。
// マージは、ユーザーが行うものなので、だれの操作でも止める。
//
// Claude Code は、Bash・PowerShell・Monitor を使う前に、このスクリプトを呼ぶ（PreToolUse）。
// 標準入力に JSON（tool_name、tool_input、サブエージェントの中なら agent_id）が渡される。
// 返し方は次のとおり。
//   終了コード 2: 止める（だれの操作でも止めるもの、エージェントの確認の要る操作、想定外の異常）
//   標準出力の JSON の "ask": 確認の画面を出す（相談役の確認の要る操作）
//   何も出さず終了コード 0: 何も決めない（それ以外のコマンド）
// 1つのコマンドの文に、止める操作と確認の要る操作が一緒にあるときは、止めるほうを優先する。
//
// 相談役も含めて、だれの操作でも止めるもの:
//   一括の削除（中身ごと消す指定の付いた rm や Remove-Item など）で、次の場所を指すもの: ルート、ホーム、ドライブ、
//     今のフォルダと上のフォルダ、すべての指定（*）、作業のフォルダとそれを含む上のフォルダ、
//     Git の記録のフォルダ .git とその下、守りのファイルを置くフォルダ .claude とその下
//   管理者の権限（sudo）を付けた、中身ごとの削除（消し先は問わない）と、find で見つけたものを消す操作
//   ディスクを書きつぶす操作と作り直す操作（dd、mkfs、Format-Volume、Clear-Disk、Initialize-Disk、diskpart）
//   マージ（gh pr merge と、gh api の /merge・/merges と、GraphQL のマージとその予約）
// エージェントでは止め、相談役では確認の画面を出すもの:
//   Docker の消す操作（prune、volume rm、compose down -v、rm -v）
//   作ったものの公開（npm・pnpm・yarn の publish、Maven の deploy、Docker の push）
//   まだコミットしていない変更や退避した変更を、まとめて捨てる Git の操作（reset --hard、clean（試すだけの -n は除く）、stash drop・clear、
//     作業のフォルダ全体を指す checkout・restore・rm -f、強制の checkout・switch など）
//   Git の枝・印・操作の履歴・使われていないデータ・変更の残った作業フォルダを、消すか強制で上書きする操作
//     （branch -D、tag -d、update-ref -d、reflog expire、gc --prune、prune、worktree remove --force など）
//   GitHub 側の枝を強制で上書きするか消すプッシュと、まとめて送り出すプッシュ（--force、--delete、--mirror、--all、--tags、+枝、:枝 など）
//   ログインの代わりになる文字列を出せる Git の操作（git credential）
//   データベースの表などを丸ごと消す操作（psql に渡す DROP、dropdb）
//   GitHub のリリースとリポジトリの削除
//   ファイルを探す道具（find）で見つけたものを消す操作（-delete、-exec rm など）
//   消し先を、ほかの命令の結果から受け取る削除（xargs や、PowerShell のパイプ）
//   中身を読み取れない Git か gh の操作
// プッシュと gh は、エージェントと相談役で、止める範囲が違う:
//   プッシュ: エージェントのものは、すべて止める。相談役では、上の強制などの形だけ、確認の画面を出す。
//   gh: エージェントでは、見るだけの操作（GH_READ_ONLY と、gh api で読む形）のほかを止める。
//     相談役では、見るだけの操作と、Issue やプルリクエストのふだんの操作（GH_DAILY）のほかは、確認の画面を出す。
//     実行役と守りの実装役の gh は、見るだけの操作も block-publish.js が止める。
//
// このスクリプトは、渡されたコマンドを実行しない。
// node が見つからない、時間切れなど、スクリプトの外の異常は、設定の onFailure: "block" で止める。
// コマンドの文面の分け方は、見るものごとに違う。
//   一括の削除、ディスク、Docker、公開、データベースなど: このファイルの splitSegments と tokenize（前からの分け方）。
//     別のシェルに文字列で渡す形は、-c で渡す一括の削除だけを見る。$( … ) の中までは防がない。
//   一括の削除のうち、消し先をほかの命令の結果から組み立てるか受け取る形、くり返しと場合分けの中身、
//     シェルに -c で渡す文字列: 共通の部品（command-calls.js）の everySegment。
//     前からの分け方では見えないため（checkGivenTargets と checkNestedBulkDeletes）。
//   Git と gh: 前からの分け方に加えて、共通の部品（command-calls.js）で、シェルに渡す文字列の中と、
//     置き換えて実行されるところも見る。役の操作では、Git だけ、引用符の中なども広く見る。どちらかが当たれば当たりとする。
// わざと書き方を変えてすり抜ける形までは防がない。

// 'use strict' は、書き間違い（宣言していない変数への代入など）を、黙って通さずに異常として扱う指定。
'use strict';

const path = require('path');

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

// Git と gh の呼び出しの見分け方。読み込みに失敗しても止まるように、上の受け皿のあとで読み込む。
const {
  findCalls, findCallsAnywhere, everyCall, everySegment, looseSegments, pathsInWord, mayMatchName,
  readGitCall, readOptions, isLongOption,
} = require('./command-calls.js');

// だれの操作でも止めるものの理由。
const BULK_REASON =
  'まとめて消す操作（ルート、ホーム、ドライブ、今のフォルダ、上のフォルダ、作業のフォルダとその上のフォルダ、Git の記録のフォルダ .git とその下、守りのファイルを置くフォルダ .claude、すべての指定）は、どの役も行いません';
const SUDO_REASON = '管理者の権限を付けて中身ごと消す操作は、どの役も行いません';
const DISK_REASON = 'ディスクを書きつぶす操作や作り直す操作は、どの役も行いません';
const MERGE_REASON = 'マージ（命令でも API でも）は、ユーザーが行います。どの役も行いません';

// 確認の要る操作の種類と、その説明。エージェントでは止め、相談役では確認の画面を出す。
const CONFIRM_LABELS = {
  docker: 'Docker のデータなどを消す操作（使っていないものの一括削除、データの保存場所の削除など）',
  publish: '作ったものを外に公開する操作（部品の配布先や、Docker のイメージ置き場への送り出し）',
  git: 'まだコミットしていない変更や退避した変更を、まとめて捨てる Git の操作',
  gitRecords: 'Git の枝・印・操作の履歴・使われていないデータ・変更の残った作業フォルダを、消すか強制で上書きする操作',
  forcedPush: 'GitHub 側の枝を強制で上書きするか消すプッシュ、またはまとめて送り出すプッシュ',
  anyPush: 'プッシュ',
  credential: 'ログインの代わりになる文字列を表に出せる Git の操作（git credential）',
  database: 'データベースの表などを丸ごと消す操作',
  github: 'GitHub のリリースやリポジトリを消す操作',
  ghWrite: 'GitHub に書き込む操作（gh）',
  ghOther: '見るだけともふだんの操作とも判断できない GitHub の操作（gh）',
  find: 'ファイルを探す道具で、見つかったものを消す操作',
  givenDelete: '消し先を、ほかの命令の結果から受け取って消す操作（何が消えるかが、文面から決まらないもの）',
  unreadable: '中身を読み取れない Git か GitHub の操作（引用符が閉じていない、入れ子が深すぎるなど）',
};

// 削除の命令の名前（小文字で比べる）。rm は Bash の命令で、PowerShell では Remove-Item の別名でもある。
const DELETE_COMMANDS = new Set(['rm', 'remove-item', 'ri', 'rd', 'rmdir', 'del', 'erase']);

// ディスクを書きつぶす、作り直す命令の名前（小文字で比べる）。mkfs.ext4 のような形は、別に見る。
const DISK_COMMANDS = new Set(['dd', 'mkfs', 'format-volume', 'clear-disk', 'initialize-disk', 'diskpart']);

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
  ['xargs', new Set(['-I', '-n', '-P', '-d', '-L', '-s', '-a', '-E',
    '--max-args', '--max-procs', '--delimiter', '--max-chars', '--arg-file', '--process-slot-var'])],
]);

// くり返しと場合分けの中身の前に付く語。後ろの語が命令になる。
const BODY_KEYWORDS = new Set(['do', 'then', 'else']);

// -c の後ろの文字列を、命令として動かすシェルの名前。
const SCRIPT_SHELLS = new Set(['bash', 'sh', 'zsh', 'dash', 'ksh']);

// 後ろの文字を、そのまま出力する命令の名前。消す命令に渡す消し先が、文面に書いてある形を見分けるために使う。
const PRINT_COMMANDS = new Set(['echo', 'printf', 'write-output']);

// Docker で、後ろに prune を付けると使っていないものをまとめて消す対象の名前。
const PRUNE_TARGETS = new Set(['system', 'container', 'image', 'volume', 'network', 'builder', 'buildx']);

// 部品を配布先に送り出す命令の名前（後ろに publish を付けたとき）。
const PUBLISH_TOOLS = new Set(['npm', 'pnpm', 'yarn']);

// Maven と、このプロジェクトの Maven の入り口（Maven Wrapper）の名前。
const MAVEN_TOOLS = new Set(['mvn', 'mvnw']);

// Git の命令の前に付く指定のうち、後ろに値を1つ取るもの（git -C フォルダ など）。
const GIT_GLOBAL_VALUE_FLAGS = new Set(['-C', '-c', '--git-dir', '--work-tree', '--namespace']);

// 作業のフォルダの場所。Claude Code が hook に渡す CLAUDE_PROJECT_DIR を使い、
// ないときは、このスクリプトの場所（.claude/hooks/）から2つ上をたどる。
// 比べやすいように、下の normalizeAbsolute の形にそろえておく。
const WORKSPACE = normalizeAbsolute(
  process.env.CLAUDE_PROJECT_DIR || path.resolve(__dirname, '..', '..'),
);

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

// 命令の名前を取り出す。パス付き（/bin/rm、./mvnw）や .exe・.cmd・.bat 付きでも、名前だけにして小文字にする。
function commandName(word) {
  const base = word.replace(/\\/g, '/').split('/').pop();
  return base.replace(/\.(exe|cmd|bat)$/i, '').toLowerCase();
}

// 前に付く言葉（sudo など）、その言葉の指定（-u など）、環境変数の代入（A=b）を読み飛ばし、
// 命令の位置（index）と、読み飛ばした言葉に sudo があったか（sudo）、xargs があったか（xargs）を返す。
// 命令がなければ index は -1。
function findCommand(words) {
  let i = 0;
  let sudo = false;
  let xargs = false;
  while (i < words.length) {
    const w = words[i];
    if (/^[A-Za-z_][A-Za-z0-9_]*=/.test(w)) { i++; continue; }
    const name = commandName(w);
    const valueFlags = WRAPPERS.get(name);
    if (valueFlags) {
      if (name === 'sudo') sudo = true;
      if (name === 'xargs') xargs = true;
      i++;
      while (i < words.length && words[i].startsWith('-')) {
        // 値を取る指定なら、その値も飛ばす（-u root）。-uroot のように続けて書いた形は、1語なので飛ばさない。
        i += valueFlags.has(words[i]) ? 2 : 1;
      }
      continue;
    }
    return { index: i, sudo, xargs };
  }
  return { index: -1, sudo, xargs };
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

// 省略なしの場所の指定を、比べやすい形にそろえる。
//   \ を / に、大文字を小文字に、Windows のドライブの書き方（C:/…）を Git Bash の書き方（/c/…）にそろえ、
//   . と .. をたたみ、後ろの / と /* を外す。
// 省略なしの場所の指定でない（/ でもドライブでも始まらない）ときは、null を返す。
function normalizeAbsolute(word) {
  let t = word.replace(/\\/g, '/').toLowerCase();
  const drive = /^([a-z]):(\/|$)/.exec(t);
  if (drive) t = '/' + drive[1] + t.slice(2);
  if (!t.startsWith('/')) return null;
  // path.posix.normalize は、/ で区切る書き方のまま、. と .. と続いた / をたたむ（/a/./b/../c → /a/c）。
  t = path.posix.normalize(t);
  let prev;
  do {
    prev = t;
    t = t.replace(/\/\*$/, '').replace(/\/+$/, '');
  } while (t !== prev);
  return t;
}

// 消し先が、まとめて消してはいけない場所かを調べる。
// 区切りの \ を / にそろえ、後ろの /* や / を外してから、次のどれかなら危ないとする。
//   ルート（/）、ホーム（~、$HOME）、今のフォルダ（.）、上のフォルダ（..）、
//   すべての指定（*）、Windows のドライブ（C:\、/c/ など）、
//   Git の記録（.git という名前のもの）とその下（.github/ や .gitignore は、別の名前なので当たらない）、
//   守りのファイルを置くフォルダ（.claude）とその下、
//   作業のフォルダか、それを含む上のフォルダを、省略なしの場所の指定で指したもの
// .git と .claude は、* ? [ ] を使って、その名前に当たりうる書き方（.git* など）も当てる。
// 作業のフォルダの中の小さなフォルダ（dir や dir/*、省略なしの場所の指定で指したものも）は、ふつうの削除として通す。
function isDangerousTarget(word) {
  let t = word.replace(/\\/g, '/').toLowerCase();
  // ${HOME} の形をそろえる。語の後ろのかっこを外す処理（tokenize）で ${home になっていることもある。
  // replace の2つ目に関数を渡すと、当たった部分ごとに関数が呼ばれ、( ) で取り出した部分（name）が渡される。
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
  if (parts.some((p) => mayMatchName(p, '.git'))) return true; // Git の記録とその下
  if (parts.some((p) => mayMatchName(p, '.claude'))) return true; // 守りのファイルを置くフォルダとその下
  // 作業のフォルダそのものか、それを含む上のフォルダ（作業のフォルダがその下にある場所）。
  const absolute = normalizeAbsolute(word);
  if (absolute !== null && WORKSPACE !== null) {
    if (absolute === WORKSPACE || WORKSPACE.startsWith(absolute + '/')) return true;
  }
  return false;
}

// 1つのかたまりが、中身ごと消す削除の命令か（再帰の指定があるか）を調べる。
function isRecursiveDelete(words, at) {
  if (!DELETE_COMMANDS.has(commandName(words[at]))) return false;
  return words.slice(at + 1).some(isRecursiveFlag);
}

// 1つのかたまりが、まとめて消す操作かを調べる。
function isBulkDelete(words, at) {
  if (!isRecursiveDelete(words, at)) return false;
  // 指定（- で始まる語）でないものを、消し先とみなす。"--" は、指定の終わりの印なので外す。
  // 1つの語で、いくつかの場所を指す形（{a,b} や、PowerShell の a,b）は、1つずつに分けた形でも見る。
  return words.slice(at + 1).filter((w) => w !== '--' && !w.startsWith('-'))
    .some(pointsAtDanger);
}

// 1つの語が、まとめて消してはいけない場所を指すか。いくつかの場所を指す形は、1つずつに分けた形でも見る。
function pointsAtDanger(word) {
  return isDangerousTarget(word) || pathsInWord(word).some(isDangerousTarget);
}

// 語の中の、ほかの命令の結果に置き換わるところ（$( … )、` … `、PowerShell の ( … )）を、意味のない1文字に置き換える。
// 残りの、文面に書いてあるところだけを、場所の名前として見るために使う。
function hideSubstitutions(word) {
  let shown = '';
  let depth = 0; // かっこの深さ
  let inBackticks = false;
  for (const c of word) {
    if (c === '`' && depth === 0) {
      if (inBackticks) shown += '_';
      inBackticks = !inBackticks;
    } else if (!inBackticks && c === '(') {
      depth++;
    } else if (!inBackticks && c === ')' && depth > 0) {
      depth--;
      if (depth === 0) shown += '_';
    } else if (!inBackticks && depth === 0) {
      shown += c;
    }
  }
  return shown;
}

// 消し先を、ほかの命令の結果から組み立てるか、受け取る形を調べる（shell は、文面の読み方。'bash' か 'powershell'）。
//   Git の記録や守りのフォルダなど、まとめて消してはいけない場所を指すと文面から分かるものは、その場で止める。
//   一覧を受け取って消すもの（xargs、PowerShell のパイプ）で、消し先が文面から決まらないものは、
//   中身ごと消す指定がなくても、何が消えるか分からないので、確認の要る操作とする。
function checkGivenTargets(command, shell, confirm) {
  try {
    for (const { words, piped, shell: reading, feeders } of everySegment(command, shell)) {
      const { index: at, xargs } = findCommand(words);
      if (at < 0 || !DELETE_COMMANDS.has(commandName(words[at]))) continue;
      const args = words.slice(at + 1);
      // $_ は、PowerShell で、パイプで受け取ったものを1つずつ指す名前（ForEach-Object の中など）。
      const isGiven = xargs || (reading === 'powershell' && (piped || args.some((w) => /\$(?:_|psitem)\b/i.test(w))));
      if (isRecursiveDelete(words, at)) {
        // 結果に置き換わるところを除いた残りを見る。ほかの語は、前からの分け方（isBulkDelete）が見ている。
        const assembled = args.filter((w) => !w.startsWith('-') && (isGiven || /[(`]/.test(w)));
        if (assembled.map(hideSubstitutions).some(pointsAtDanger) || assembled.some(isGitPlace)) block(BULK_REASON);
        if (isGiven && [...feeders()].flatMap((given) => printedWords(given.words, reading)).some(pointsAtDanger)) {
          block(BULK_REASON);
        }
      }
      if (isGiven) confirm.add('givenDelete');
    }
    checkNestedBulkDeletes(command, shell);
  } catch (e) {
    // 入れ子が深すぎるなどで読めないときは、確認の要る操作とする（block は、例外を使わずに終わるので、ここには来ない）。
    confirm.add('unreadable');
  }
}

// 語が、Git に言わせた場所そのものを指すか。作業フォルダの一番上なら、その全体を指す形だけを、
// Git の記録の場所なら、その下を指す形も当てる。
function isGitPlace(word) {
  // 語の初めの、置き換わるところ（$( … )、` … `、PowerShell の ( … )）の中身と、その後ろ。
  const found = /^(?:\$?\(([^()`]*)\)|`([^()`]*)`)([\s\S]*)$/.exec(word);
  if (found === null) return false;
  const inner = found[1] === undefined ? found[2] : found[1];
  const words = inner.trim().split(/\s+/);
  if (/[;&|]/.test(inner) || commandName(words[0]) !== 'git') return false;
  const git = readGitCall(words.slice(1));
  if (git === null || git.sub !== 'rev-parse') return false;
  if (git.args.some((arg) => /^--(?:git-dir|absolute-git-dir|git-common-dir)$/.test(arg))) return true;
  if (!git.args.includes('--show-toplevel')) return false;
  // 場所の後ろを、. と .. をたたんでから見る。上のフォルダそのものも、作業フォルダを含むので当てる。
  const rest = path.posix.normalize('./' + found[3].replace(/\\/g, '/')).replace(/\/?\*?$/, '');
  return rest === '' || rest === '.' || rest.split('/').every((part) => part === '..');
}

// くり返しと場合分けの中身（do・then・else のすぐ後ろ）と、シェルに -c で渡した文字列の中の、まとめて消す操作を止める。
//   前からの分け方では、do などを命令の名前と読み、渡した文字列の中を見ないため。
//   inScript: command が、シェルに渡した文字列か。そのときは、すべての命令を見る。
function checkNestedBulkDeletes(command, shell, inScript = false) {
  for (const { words } of everySegment(command, shell)) {
    const isBody = BODY_KEYWORDS.has(words[0]);
    const body = isBody ? words.slice(1) : words;
    const { index: at } = findCommand(body);
    if (at < 0) continue;
    if ((inScript || isBody) && isRecursiveDelete(body, at)
      && (isBulkDelete(body, at) || body.slice(at + 1).some(isGitPlace))) block(BULK_REASON);
    const script = scriptGiven(body, at);
    if (script !== null) checkNestedBulkDeletes(script, 'bash', true);
  }
}

// シェルを -c で呼ぶ命令なら、渡した文字列を返す。ちがえば null。
//   -c の前は、指定（-o は、次の語が値）だけのときに限る（スクリプトの名前の後ろの -c は、シェルの指定ではないため）。
function scriptGiven(words, at) {
  if (!SCRIPT_SHELLS.has(commandName(words[at]))) return null;
  const args = words.slice(at + 1);
  const flag = args.findIndex((w) => /^-[A-Za-z]*c$/.test(w));
  if (flag < 0 || !args.slice(0, flag).every((w, i) => /^[-+]/.test(w) || /^[-+][A-Za-z]*[oO]$/.test(args[i - 1] || ''))) return null;
  const script = args.slice(flag + 1).find((w) => !w.startsWith('-'));
  return script === undefined ? null : script;
}

// 区間の語が、文字をそのまま出力する命令なら、出力する語を返す。ほかは、空の並び。
//   PowerShell では、文字列だけを書いた区間（1語か、, で並べた形）も、その文字列を出力する。
function printedWords(words, shell) {
  const { index: at } = findCommand(words);
  if (at < 0) return [];
  const name = commandName(words[at]);
  const isPrint = PRINT_COMMANDS.has(name);
  const isLiteral = shell === 'powershell' && (words.length === at + 1 || words[at].endsWith(','));
  if (!isPrint && !isLiteral) return [];
  // printf の \n などは、語の切れ目とみなす。ほかの命令では、Windows のパスの区切りかもしれないので、分けない。
  const separator = name === 'printf' ? /\s+|\\[nrt0]/ : /\s+/;
  return words.slice(isPrint ? at + 1 : at).flatMap((w) => w.split(separator)).filter((w) => w !== '');
}

// 1つのかたまりが、ディスクを書きつぶす、作り直す命令かを調べる（mkfs.ext4 のような形も）。
function isDiskCommand(words, at) {
  const name = commandName(words[at]);
  return DISK_COMMANDS.has(name) || name.startsWith('mkfs.');
}

// 1つのかたまりが、Docker の消す操作かを調べる。
//   prune: system・container・image・volume・network・builder（buildx）の後ろの prune
//   volume rm（volume remove）
//   compose down に -v か --volumes を付けたもの（docker compose と docker-compose の両方）
//   rm（container rm、container remove）に -v か --volumes を付けたもの（入れ物をデータの保存場所ごと消す）
function isDockerDelete(words, at) {
  const name = commandName(words[at]);
  if (name !== 'docker' && name !== 'docker-compose') return false;
  const rest = words.slice(at + 1);
  // 指定でない語だけを並べる（-H host のような値付きの指定の値も混ざるが、並びで見るので困らない）。
  const positionals = rest.filter((w) => !w.startsWith('-')).map((w) => w.toLowerCase());
  const flags = rest.filter((w) => w.startsWith('-')).map((w) => w.toLowerCase());
  for (let i = 1; i < positionals.length; i++) {
    const before = positionals[i - 1];
    const here = positionals[i];
    if (here === 'prune' && PRUNE_TARGETS.has(before)) return true;
    if (before === 'volume' && (here === 'rm' || here === 'remove')) return true;
  }
  const isCompose = name === 'docker-compose' || positionals.includes('compose');
  const isDown = positionals.includes('down');
  const removesVolumes = flags.some((f) => f === '-v' || f.split('=')[0] === '--volumes');
  if (isCompose && isDown && removesVolumes) return true;
  // docker rm の短い指定は -f・-l・-v で、-fv のようにまとめても書ける。v を含めば保存場所ごと消す。
  const rmVolumes = flags.some((f) => /^-[flv]+$/.test(f) && f.includes('v')) ||
    flags.some((f) => f.split('=')[0] === '--volumes');
  const isRm = name === 'docker' && (positionals[0] === 'rm' ||
    positionals.some((w, i) => i > 0 && positionals[i - 1] === 'container' && (w === 'rm' || w === 'remove')));
  return isRm && rmVolumes;
}

// 1つのかたまりが、作ったものを外に公開する操作かを調べる。
//   npm publish（pnpm publish、yarn publish、yarn npm publish も）
//   mvn deploy（mvn clean deploy のように、ほかの段階と並べた形や、deploy:deploy の形も）。./mvnw と mvnw.cmd も
//   docker push、docker image push、docker compose push（docker manifest push など、push を含む形も）、
//   docker buildx build --push（作ってすぐ送り出す形）
function isPublish(words, at) {
  const name = commandName(words[at]);
  const rest = words.slice(at + 1);
  const positionals = rest.filter((w) => !w.startsWith('-')).map((w) => w.toLowerCase());
  if (PUBLISH_TOOLS.has(name)) return positionals.includes('publish');
  if (MAVEN_TOOLS.has(name)) return positionals.some((w) => w === 'deploy' || w.startsWith('deploy:'));
  if (name === 'docker' || name === 'docker-compose') {
    if (positionals.includes('push')) return true;
    return rest.some((w) => w.toLowerCase().split('=')[0] === '--push');
  }
  return false;
}

// 語が、作業のフォルダ全体を指す Git の場所の指定（.、./、*、:/ など）かを調べる。
function isWholeTreePathspec(word) {
  let t = word;
  let prev;
  do {
    prev = t;
    t = t.replace(/\/\*$/, '').replace(/\/+$/, '');
  } while (t !== prev);
  return t === '.' || t === '*' || t === ':' || t === ':*';
}

// 指定（full。--dry-run など）を打ち消す指定（--no-dry-run など。略記も）があるかを調べる。
// 打ち消しは後ろにあるほうが効くが、順番は見ずに、あれば打ち消されたものとみなす（止める側に寄せる）。
function isNegated(args, full) {
  return args.some((w) => isLongOption(w, '--no-' + full.slice(2)));
}

// git clean の指定に、試すだけの指定（-n、--dry-run）があるかを調べる。打ち消されていれば、ないものとする。
// -nfd のようにまとめた短い指定の中の n も拾う。-e（除外の型）の値は、指定として見ない
// （git clean -fd -e -n の -n は型の値で、試すだけの指定ではない）。
// まとめた短い指定の中で e が出たら、その後ろの文字はすべて型の値になる（-fen の n は値）。
function isCleanDryRun(args) {
  if (isNegated(args, '--dry-run')) return false;
  for (let i = 0; i < args.length; i++) {
    const w = args[i];
    if (w === '--') return false; // ここから後ろは場所の指定
    if (w === '--dry-run') return true;
    if (w === '--exclude') { i++; continue; } // 次の語は値
    if (w.startsWith('--')) continue;
    if (/^-[a-zA-Z]+$/.test(w)) {
      for (let j = 1; j < w.length; j++) {
        if (w[j] === 'n') return true;
        if (w[j] === 'e') {
          if (j === w.length - 1) i++; // -e だけ、または -fde のように末尾が e なら、次の語が値
          break;
        }
      }
    }
  }
  return false;
}

// 1つのかたまりが、まだコミットしていない変更や退避した変更をまとめて捨てる Git の操作かを、前からの分け方で調べる。
function isGitDiscard(words, at) {
  if (commandName(words[at]) !== 'git') return false;
  // git の後ろの指定（-C フォルダ など）を飛ばして、git の命令（checkout など）を探す。
  let i = at + 1;
  while (i < words.length && words[i].startsWith('-')) {
    i += GIT_GLOBAL_VALUE_FLAGS.has(words[i]) ? 2 : 1;
  }
  if (i >= words.length) return false;
  return discardsChanges(words[i].toLowerCase(), words.slice(i + 1));
}

// Git の命令（sub）と後ろの語（args）が、まだコミットしていない変更や退避した変更を、まとめて捨てるものかを調べる。
//   checkout: 場所の指定が作業のフォルダ全体（git checkout .、git checkout -- .、git checkout HEAD -- .）か、
//             -f（--force）を付けたもの
//   switch: --discard-changes か -f（--force）を付けたもの
//   restore: 場所の指定が作業のフォルダ全体で、作業のフォルダの中身を戻すもの
//            （--staged だけの形は、コミットに入れる準備だけを取り消すので外す。--staged --worktree は当たる）
//   stash drop、stash clear
//   reset --hard
//   clean（-n、--dry-run を付けた、試すだけの形は外す）
function discardsChanges(sub, args) {
  const positionals = args.filter((w) => !w.startsWith('-'));
  const flags = args.filter((w) => w.startsWith('-'));
  const hasShort = (letter) => flags.some((f) => /^-[a-zA-Z]+$/.test(f) && f.includes(letter));
  const wholeTree = positionals.some(isWholeTreePathspec);
  switch (sub) {
    case 'checkout':
      return wholeTree || flags.includes('--force') || hasShort('f');
    case 'switch':
      return flags.includes('--discard-changes') || flags.includes('--force') || hasShort('f');
    case 'restore': {
      if (!wholeTree) return false;
      const staged = (flags.includes('--staged') || hasShort('S')) && !isNegated(flags, '--staged');
      const worktree = flags.includes('--worktree') || hasShort('W');
      return !staged || worktree;
    }
    case 'stash':
      return positionals.length > 0 && ['drop', 'clear'].includes(positionals[0].toLowerCase());
    case 'reset':
      return flags.includes('--hard');
    case 'clean':
      return !isCleanDryRun(args);
    default:
      return false;
  }
}

// Git の操作ごとの、値を取る指定（[短い指定の文字, 長い指定の名前]）。値を、指定と取り違えないために使う。
// ここにない指定の値は、指定か名前として読む（止める側に寄る）。
const GIT_VALUE_OPTIONS = new Map([
  ['branch', ['u', ['--set-upstream-to', '--sort', '--format', '--points-at']]],
  ['tag', ['mFu', ['--message', '--file', '--local-user', '--sort', '--format', '--points-at', '--cleanup', '--trailer']]],
  ['update-ref', ['m', []]],
  ['reflog', ['', ['--expire', '--expire-unreachable']]],
  ['prune', ['', ['--expire']]],
  ['reset', ['', ['--pathspec-from-file']]],
  ['rm', ['', ['--pathspec-from-file']]],
  ['push', ['o', ['--push-option', '--repo', '--receive-pack', '--exec']]],
]);

// Git の1つの呼び出しを調べて、確認の要る操作なら、その種類（CONFIRM_LABELS の名前）を返す。ちがえば null。
// 長い指定は、略記（--forc など）も当てる。
function judgeGit(sub, args, isAgent) {
  if (sub === 'credential' || sub.startsWith('credential-')) return 'credential';
  if (discardsChanges(sub, args)) return 'git';

  const { shorts, longs, rest } = readOptions(args, ...(GIT_VALUE_OPTIONS.get(sub) || []));
  const has = (letters, ...names) => [...letters].some((letter) => shorts.has(letter))
    || names.some((full) => longs.some((name) => isLongOption(name, full)));
  const force = has('f', '--force');
  const dryRun = (shorts.has('n') || longs.includes('--dry-run')) && !isNegated(longs, '--dry-run');
  const when = (found, kind) => (found ? kind : null);

  switch (sub) {
    case 'branch': // -D・-M・-C は、-d・-m・-c に強制を付けたもの
      return when(has('DMC') || (force && has('dmc', '--delete', '--move', '--copy')), 'gitRecords');
    case 'tag': // -F（文面をファイルから読む）は、-f と大文字と小文字で分かれる
      return when(force || has('d', '--delete'), 'gitRecords');
    case 'update-ref': // --stdin は、消す指示を標準入力で渡せるので、中身が見えない
      return when(has('d', '--delete', '--stdin'), 'gitRecords');
    case 'reflog':
      return when(['expire', 'delete', 'drop'].includes(rest[0]) && !dryRun, 'gitRecords');
    case 'gc': // --no-prune は、先頭が違うので当たらない
      return when(has('', '--prune'), 'gitRecords');
    case 'prune':
      return when(!dryRun, 'gitRecords');
    case 'worktree':
      return when(rest[0] === 'remove' && force, 'gitRecords');
    case 'reset': // --hard の略記と --merge（--hard そのものは、上の discardsChanges が当てる）
      return when(has('', '--hard', '--merge'), 'git');
    case 'rm':
      return when(force && (!has('', '--cached') || isNegated(longs, '--cached')) && rest.some(isWholeTreePathspec), 'git');
    case 'push': {
      if (isAgent) return 'anyPush';
      // --force-with-lease は、--force で始まる名前としてまとめて当てる。+枝 は強制の上書き、:枝 は削除。
      const forced = force || longs.some((name) => name.startsWith('--force'))
        || has('d', '--delete', '--prune', '--mirror', '--all', '--branches', '--tags')
        || rest.some((w) => /^[+:]/.test(w));
      return when(forced, 'forcedPush');
    }
    default:
      return null;
  }
}

// gh の見るだけの操作。「まとまりと操作の並び」の全体で決める（値や引数に同じ語があっても当てないため）。
// ここにないものは、すべて「そのほか」になる。わざと外しているもの:
//   config（ログインの代わりになる文字列を出しうる）、pr checkout と run download（外の人の変更やファイルを取り込みうる）。
const GH_READ_ONLY = new Set([
  'version', 'help', 'status',
  'search code', 'search commits', 'search issues', 'search prs', 'search repos',
  'auth status',
  'repo list', 'repo view', 'repo deploy-key list', 'repo autolink list', 'repo autolink view',
  'issue list', 'issue view', 'issue status',
  'pr list', 'pr view', 'pr status', 'pr checks', 'pr diff',
  'run list', 'run view', 'run watch', 'workflow list', 'workflow view',
  'release list', 'release view', 'label list',
  'ruleset list', 'ruleset view', 'ruleset check',
  'cache list', 'secret list', 'variable list', 'variable get', 'gist list', 'gist view',
]);

// gh のふだんの操作。相談役では何も決めず、エージェントでは止める。
const GH_DAILY = new Set([
  'issue create', 'issue edit', 'issue comment', 'issue close', 'issue reopen',
  'pr create', 'pr edit', 'pr comment', 'pr close', 'pr reopen', 'pr ready',
  'run rerun', 'run cancel',
]);

// 上の2つにあっても、この指定が付いたら「そのほか」にするもの（ログインの代わりの文字列を出す、枝やコメントを消す）。
// 短い指定は、まとめた形（-at など）も当てる。
const GH_EXCEPTIONS = new Map([
  ['auth status', /^(?:-[A-Za-z]*t|--show-token(?:=|$))/],
  ['pr close', /^(?:-[A-Za-z]*d|--delete-branch(?:=|$))/],
  ['pr comment', /^--delete-last(?:=|$)/],
  ['issue comment', /^--delete-last(?:=|$)/],
]);

// GraphQL（gh api graphql）で、マージするか、マージの予約をする操作の名前。
const GRAPHQL_MERGE = /mergePullRequest|enablePullRequestAutoMerge|enqueuePullRequest|mergeBranch/i;

// gh の1つの呼び出しの扱いを決める。command は、コマンドの文面の全体。
// 戻り値: 'read'（見るだけ）、'daily'（ふだんの操作）、'merge'（マージ）、'other'（そのほか）。
function classifyGh(args, command) {
  // 呼び出しの全体が gh --version か、gh [まとまり [操作]] --help のとき。
  if (args.length === 1 && args[0] === '--version') return 'read';
  if (args.length <= 3 && args[args.length - 1] === '--help'
    && args.slice(0, -1).every((w) => /^[a-z][a-z-]*$/.test(w))) return 'read';

  // 先頭から、-R 相手（--repo 相手）だけを読み飛ばして、名前の並びを取り出す。ほかの指定が出たら、そこで終わる。
  const names = [];
  for (let i = 0; i < args.length; i++) {
    if (args[i] === '-R' || args[i] === '--repo') i++;
    else if (/^(?:-R|--repo=)./.test(args[i])) continue;
    else if (args[i].startsWith('-')) break;
    else names.push(args[i]);
  }
  if (names[0] === 'api') return classifyGhApi(args.slice(args.indexOf('api') + 1), command);
  // まとまりと操作の間に、知らない指定がある形も、マージなら止める。
  if (names[0] === 'pr' && (names.length > 1 ? names[1] === 'merge' : args.includes('merge'))) return 'merge';

  if (names[1] === 'new') names[1] = 'create'; // gh の説明にある別名
  const key = [1, 2, 3].map((n) => names.slice(0, n).join(' '))
    .find((text) => GH_READ_ONLY.has(text) || GH_DAILY.has(text));
  if (key === undefined) return 'other';
  const exception = GH_EXCEPTIONS.get(key);
  if (exception !== undefined && args.some((w) => exception.test(w))) return 'other';
  return GH_READ_ONLY.has(key) ? 'read' : 'daily';
}

// gh api の扱いを決める。args は、api の後ろの語。
//   見るだけ: 方法の指定がないか、すべて GET で、方法の指定がないときは、値を渡す指定もない形。
//   値を取る指定のうち、読み方を決めてあるのは、方法と値の指定だけ。ほかの指定の値は、宛先かもしれないものとして見る
//   （宛先を見落として、マージを通さないため）。
function classifyGhApi(args, command) {
  const methods = [];
  const places = []; // 宛先かもしれない語
  let sendsValues = false;
  let unclear = false;
  for (let i = 0; i < args.length; i++) {
    const w = args[i];
    // 長い指定（--method=GET と --method GET）か、短い指定（-XGET、-X=GET、-X GET）。[\s\S] は、改行も含むどの文字でも。
    const option = /^(--method|--raw-field|--field|--input)(?:=([\s\S]*))?$/.exec(w)
      || /^-([XfF])(?:=?([\s\S]+))?$/.exec(w);
    if (option) {
      const value = option[2] === undefined ? args[++i] : option[2];
      if (option[1] === '--method' || option[1] === 'X') methods.push(value);
      else sendsValues = true;
    } else if (/^-[^-]/.test(w)) {
      // ほかの短い指定。まとめた中に方法や値の指定が混ざっているかもしれなければ、読めないものとする。
      if (/[XfF]/.test(w)) unclear = true;
    } else if (!w.startsWith('--')) {
      places.push(w);
    }
  }
  // 宛先のパスの最後が /merge か /merges（? の後ろと、終わりの / は除く）。方法は問わない。
  if (places.some((p) => /\/merges?$/i.test(p.split(/[?#]/)[0].replace(/\/+$/, '')))) return 'merge';
  // GraphQL は、値を別の行（ヒアドキュメント）で渡すこともあるので、コマンドの文面の全体で、マージの名前を探す。
  if (places.some((p) => /(^|\/)graphql$/i.test(p))) return GRAPHQL_MERGE.test(command) ? 'merge' : 'other';
  if (unclear || places.length === 0) return 'other';
  if (methods.length > 0) return methods.every((method) => method === 'GET') ? 'read' : 'other';
  return sendsValues ? 'other' : 'read';
}

// コマンドの文面の中の、Git と gh の呼び出しを1つずつ渡す（function* と yield* の説明は、command-calls.js にある）。
function* gitAndGhCalls(command, shell, isAgent) {
  yield* findCalls(command, new Set(['git', 'gh']), shell);
  // 役の操作では、Git だけ、広い見方も使う（役の守りが前からしていた見方を、引き継ぐため）。
  if (isAgent) yield* findCallsAnywhere(command, new Set(['git']), shell);
}

// コマンドの文面の中の、Git と gh の呼び出しを調べて、確認の要る操作の種類を confirm に入れる。マージは、その場で止める。
function checkGitAndGh(command, shell, isAgent, confirm) {
  for (const call of gitAndGhCalls(command, shell, isAgent)) {
    // 読めない印が出たら、そこで調べるのをやめる（続けると、時間がかかりすぎて、守りが時間切れになるため）。
    // マージだけは、確認の画面にせずに止める決まりなので、語に分けただけの見方で探しておく。
    if (call.tool === null) {
      confirm.add('unreadable');
      const named = looseSegments(command).flatMap((words) => [...everyCall(words, new Set(['gh']))]);
      if (named.some(({ args }) => classifyGh(args, command) === 'merge')) block(MERGE_REASON);
      return;
    }
    if (call.broken) confirm.add('unreadable');
    if (call.tool === 'git') {
      const git = readGitCall(call.args);
      const kind = git === null ? null : judgeGit(git.sub, git.args, isAgent);
      if (kind !== null) confirm.add(kind);
    } else if (call.tool === 'gh') {
      const kind = classifyGh(call.args, command);
      if (kind === 'merge') block(MERGE_REASON);
      if (kind === 'other') confirm.add('ghOther');
      if (kind === 'daily' && isAgent) confirm.add('ghWrite');
    }
  }
}

// 1つのかたまりが、GitHub のリリースかリポジトリを消す操作（gh release delete、gh repo delete）かを調べる。
function isGithubDelete(words, at) {
  if (commandName(words[at]) !== 'gh') return false;
  const positionals = words.slice(at + 1).filter((w) => !w.startsWith('-')).map((w) => w.toLowerCase());
  return positionals.some((w, i) => i > 0 && w === 'delete' && ['release', 'repo'].includes(positionals[i - 1]));
}

// 1つのかたまりが、ファイルを探す道具（find）で、見つかったものを消す操作かを調べる。
//   -delete、または -exec・-execdir・-ok・-okdir の後ろに削除の命令（rm など）を呼ぶ形
function isFindDelete(words, at) {
  if (commandName(words[at]) !== 'find') return false;
  const rest = words.slice(at + 1);
  return rest.some((w, i) => {
    if (w === '-delete') return true;
    if (!['-exec', '-execdir', '-ok', '-okdir'].includes(w)) return false;
    // -exec の後ろの命令にも、sudo などの前に付く言葉がありうるので、同じ読み飛ばしを使う。
    const inner = rest.slice(i + 1);
    const found = findCommand(inner);
    return found.index >= 0 && DELETE_COMMANDS.has(commandName(inner[found.index]));
  });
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

  // 確認の要る操作の種類を集める（Set は、同じ種類を1つにまとめる入れ物）。
  const confirm = new Set();
  let hasPsql = false;
  for (const segment of splitSegments(command)) {
    const words = tokenize(segment);
    const found = findCommand(words);
    const at = found.index;
    if (at < 0) continue;
    // だれの操作でも止めるものは、見つけた時点で止める（確認の要る操作より先に決まる）。
    if (isBulkDelete(words, at)) block(BULK_REASON);
    // 管理者の権限を付けた、探す道具で見つけたものを消す形（sudo find / -delete など）も、
    // 中身ごと消す操作と同じ働きなので、確認の画面にせずに止める。
    if (found.sudo && (isRecursiveDelete(words, at) || isFindDelete(words, at))) block(SUDO_REASON);
    if (isDiskCommand(words, at)) block(DISK_REASON);
    if (isDockerDelete(words, at)) confirm.add('docker');
    if (isPublish(words, at)) confirm.add('publish');
    if (isGitDiscard(words, at)) confirm.add('git');
    if (isGithubDelete(words, at)) confirm.add('github');
    if (isFindDelete(words, at)) confirm.add('find');
    const name = commandName(words[at]);
    if (name === 'psql') hasPsql = true;
    if (name === 'dropdb') confirm.add('database');
  }
  // psql の SQL は引用符の中に ; を含むことがあり、かたまりに分けると切れるので、
  // コマンドの文の全体で DROP を探す（大文字と小文字を区別しない。\b は語の切れ目で、dropdb には当たらない）。
  if (hasPsql && /\bdrop\b/i.test(command)) confirm.add('database');
  const shell = toolName === 'PowerShell' ? 'powershell' : 'bash';
  checkGivenTargets(command, shell, confirm);
  // agent_id は、サブエージェントの中で呼ばれたときだけ付く（今の Google Cloud の道具の守りと同じ見分け方）。
  const isAgent = Boolean(parsed.agent_id);
  checkGitAndGh(command, shell, isAgent, confirm);
  if (confirm.size === 0) return; // 確認の要る操作がなければ、何も決めない

  // [...confirm] は、Set の中身を並び（配列）に移す書き方。
  const labels = [...confirm].map((key) => CONFIRM_LABELS[key]).join('、');
  if (isAgent) block(labels + 'は、エージェントでは行いません');
  ask(labels + 'です。行ってよいか確認してください');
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
