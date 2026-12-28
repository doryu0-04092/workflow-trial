// 守りの hook のスクリプトが、パスと作業フォルダを見分けるための、共通の部品。
// 存在理由: 分けた作業フォルダ（git worktree で作った、同じ記録を共有する別のフォルダ）でも、
// 本来の作業フォルダと同じ決まりで判定するため。見分け方を1か所に置き、守りごとに違う答えにならないようにする。
// このファイルは、調べて答えを返すだけで、止めるかどうかは決めない。
// 調べられないときは例外を投げる。呼ぶ側の受け皿（uncaughtException）が、止める側に倒す。

// 'use strict' は、うっかりした書き方（宣言のない変数など）を、その場で誤りにする JavaScript の指定。
'use strict';

const path = require('path');
const fs = require('fs');
const { spawnSync } = require('child_process');

// このスクリプトが入っている作業フォルダの一番上（.claude/hooks/ から2つ上）。
const SCRIPT_ROOT = path.resolve(__dirname, '..', '..');

// Git を1回呼ぶときの、時間の上限（ミリ秒）。前からの守りのスクリプトと同じ値にそろえた。
const GIT_TIMEOUT = 10000;

// パスを、比べやすい形にそろえる。区切りを / にし、Windows では大文字と小文字を区別しないので小文字にする。
function normalizeForCompare(p) {
  const unified = p.replace(/\\/g, '/');
  return process.platform === 'win32' ? unified.toLowerCase() : unified;
}

// target が、folder そのものか、その下にあるか。
//   終わりに / を付けて比べるのは、名前の頭だけが同じ隣のフォルダ（work と work2 など）を通さないため。
function isInside(folder, target) {
  const base = normalizeForCompare(folder).replace(/\/+$/, '');
  const t = normalizeForCompare(target);
  return t === base || t.startsWith(base + '/');
}

// Windows に特有の、別の場所を指したり見分けをずらしたりできる書き方を見つける。
//   \\?\ や \\ で始まる形（特別な始まりの形と、ネットワークの場所）、~（短い名前。SRC~1 など）、
//   ドライブの指定（C:）のほかの :（ファイルの別のデータの流れ。Foo.java:x など）、
//   区切りごとの名前の終わりの . と空白（Windows は消して扱うので、別の名前に見せかけられる）。
function hasWindowsSpecialForm(p) {
  const unified = p.replace(/\\/g, '/');
  if (unified.startsWith('//')) return true;
  if (unified.includes('~')) return true;
  // 先頭の「英字1つと :」（ドライブの指定）を除いたあとに : があれば、別のデータの流れとみなす。
  if (unified.replace(/^[A-Za-z]:/, '').includes(':')) return true;
  const names = unified.split('/');
  // 区切りで分けた名前のどれかが、. か空白で終わる（. と .. だけの名前は、パスの移動なので除く）。
  if (names.some((name) => name !== '.' && name !== '..' && /[. ]$/.test(name))) return true;
  // Windows の機械の名前（CON、PRN、AUX、NUL、COM1〜9、LPT1〜9）。拡張子が付いていても、ファイルではなく機械を指す。
  // (?:\.|$) は「そのあとに . が続くか、名前がそこで終わる」の意味。i は大文字と小文字を区別しない指定。
  return names.some((name) => /^(?:con|prn|aux|nul|com[1-9]|lpt[1-9])(?:\.|$)/i.test(name));
}

// 今あるいちばん近いフォルダを本当の場所に直し、残りの名前をつないだ絶対パスを返す。
//   シンボリックリンクやジャンクションを通って、決めた場所の外を指す形を見抜くため。
//   fs.realpathSync.native は、つなぎをたどった先の本当のパスを、ディスクの上の大文字と小文字のまま返す
//   （ないパスには使えないので、上へたどる）。大文字と小文字を変えて今あるファイルを指す形も、ここで本当の名前に戻る。
//   \\ で始まる形（ネットワークの場所）は、確かめるだけで外の機械につなぎにいくので、ディスクを見ずにそのまま返す。
function resolveRealPath(absolutePath) {
  if (/^[\\/]{2}/.test(absolutePath)) return absolutePath;
  let existing = absolutePath;
  const rest = [];
  while (!fs.existsSync(existing)) {
    const parent = path.dirname(existing);
    if (parent === existing) break; // ドライブの根まで来た。
    rest.unshift(path.basename(existing));
    existing = parent;
  }
  if (!fs.existsSync(existing)) return absolutePath; // ドライブそのものがない。
  return path.join(fs.realpathSync.native(existing), ...rest);
}

// Git Bash の /c/... の形を C:/... に直し、base を基準にした絶対パスにする。
function toAbsolute(base, p) {
  return path.resolve(base, p.replace(/^\/([a-zA-Z])(?=\/|$)/, '$1:'));
}

// 本物の Git の場所（絶対パス）を、PATH から探して返す。見つからなければ例外を投げる。
//   存在理由: Windows では、コマンドの名前だけ（'git'）で呼ぶと、PATH より先に、今のフォルダや
//   cwd に置いた同じ名前のファイルが動くことがある（2026-12-26 に手元で測った。環境の変数
//   NoDefaultCurrentDirectoryInExePath がないときは、作業のフォルダに置いた偽物の git.exe が動いた）。
//   そこで、PATH の中の絶対パスのフォルダだけを順に見て、作業フォルダの外にある git を絶対パスで使う。
//   相対の書き方（. など）のフォルダと、作業フォルダの中のフォルダは、役が物を置けるので使わない。
//   outside: この中にある git は使わない、というフォルダの並び。
function findRealGit(outside) {
  const exeName = process.platform === 'win32' ? 'git.exe' : 'git';
  for (const dir of (process.env.PATH || '').split(path.delimiter)) {
    if (dir === '' || !path.isAbsolute(dir)) continue;
    const resolvedDir = path.resolve(dir);
    if (outside.some((folder) => isInside(folder, resolvedDir))) continue;
    const candidate = path.join(resolvedDir, exeName);
    try {
      if (fs.statSync(candidate).isFile()) return candidate;
    } catch (e) {
      // そのフォルダには git がない（または読めない）。次のフォルダを見る。
    }
  }
  throw new Error('本物の Git が見つからないため、作業フォルダを確かめられません');
}

// Git を呼ぶ。動かないとき、時間切れのときは、例外を投げる。戻り値は { status, stdout }。
//   GIT_ で始まる環境の変数（GIT_DIR など）は、別の記録を見せられるので渡さない。
//   literalNames が true のときに付ける GIT_LITERAL_PATHSPECS=1 は、渡した名前の中の [ ] * ? などを「型」として読ませず、
//   書いたとおりの文字として読ませる指定（公式の資料: git の ENVIRONMENT VARIABLES）。
//   存在理由: 型として読まれると、記録にない新しいファイルの名前（例: a[bc].java）が、
//   記録にある別のファイル（ab.java）に当たるため（2026-12-26 に手元で測った）。
//   git check-ignore は、この指定を受け付けずに 128 で終わるので、付けない（2026-12-28 に手元で測った）。
//   core.fsmonitor=false は、作業フォルダの Git の設定で決めた外のプログラムを動かさないための指定。
function runGit(cwd, args, literalNames) {
  const env = {};
  for (const key of Object.keys(process.env)) {
    if (!/^GIT_/i.test(key)) env[key] = process.env[key];
  }
  if (literalNames) env.GIT_LITERAL_PATHSPECS = '1';
  const git = findRealGit(knownFolders());
  const result = spawnSync(git, ['-c', 'core.fsmonitor=false', ...args], {
    cwd, env, encoding: 'utf8', timeout: GIT_TIMEOUT, windowsHide: true,
  });
  if (result.error || result.status === null) throw new Error('Git を動かせないため、作業フォルダを確かめられません');
  return { status: result.status, stdout: result.stdout };
}

// 一覧を読む前と後で、作業フォルダとして分かっている場所。この中の git は使わない。
let listed = null;
function knownFolders() {
  return listed === null ? [SCRIPT_ROOT] : [SCRIPT_ROOT, ...listed];
}

// フォルダの、作業フォルダの一番上と、共有の記録の場所を、Git に聞いて返す。Git の作業フォルダでなければ null。
function askGitFolder(folder) {
  const r = runGit(folder, ['rev-parse', '--path-format=absolute', '--show-toplevel', '--git-common-dir']);
  if (r.status !== 0) return null;
  const [top, common] = r.stdout.split(/\r?\n/);
  if (!top || !common) return null;
  return { top: resolveRealPath(path.resolve(top)), common: resolveRealPath(path.resolve(common)) };
}

// このリポジトリの作業フォルダの一覧を、本来の作業フォルダを先頭にして返す（1回だけ調べて、覚えておく）。
//   git worktree list --porcelain は、本来の作業フォルダを初めに書く（公式の資料: git-worktree の list）。
//   -z は、名前の中の特別な文字を書き換えずに、NUL で区切って出す指定。
let shared = null;
function listWorkFolders() {
  if (listed !== null) return listed;
  const self = askGitFolder(SCRIPT_ROOT);
  if (self === null) throw new Error('守りのスクリプトの場所が Git の作業フォルダでないため、確かめられません');
  shared = self.common;
  const r = runGit(SCRIPT_ROOT, ['worktree', 'list', '--porcelain', '-z']);
  if (r.status !== 0) throw new Error('作業フォルダの一覧を読めません');
  const folders = r.stdout.split('\0')
    .filter((line) => line.startsWith('worktree '))
    .map((line) => resolveRealPath(path.resolve(line.slice('worktree '.length))));
  if (folders.length === 0) throw new Error('作業フォルダの一覧が空です');
  listed = folders;
  return listed;
}

// 一覧にあるフォルダが、今も本物の作業フォルダか。
//   一覧だけを見ると、消えた作業フォルダと同じ場所に置いた別のフォルダを取り違える。
//   フォルダの中の記録だけを見ると、丸ごと写したフォルダを取り違える。そこで、両方を見る。
const genuine = new Map();
function isGenuine(folder) {
  if (!genuine.has(folder)) {
    let ok = false;
    if (fs.existsSync(folder)) {
      const found = askGitFolder(folder);
      ok = found !== null
        && normalizeForCompare(found.top) === normalizeForCompare(folder)
        && normalizeForCompare(found.common) === normalizeForCompare(shared);
    }
    genuine.set(folder, ok);
  }
  return genuine.get(folder);
}

// 書かれた場所が入っている、いちばん内側の作業フォルダを返す（つなぎはたどらない）。どの作業フォルダにも入っていなければ null。
//   分けた作業フォルダは、本来の作業フォルダの中（.claude/worktrees/ の下）にもできるので、長い順に見る。
function innermostWorkFolder(place) {
  const candidates = listWorkFolders()
    .filter((folder) => isInside(folder, place))
    .sort((a, b) => b.length - a.length);
  return candidates.find(isGenuine) || null;
}

// 絶対パスの、つなぎをたどった本当の場所が入っている、いちばん内側の作業フォルダを返す。なければ null。
function findWorkFolder(absolutePath) {
  return innermostWorkFolder(resolveRealPath(absolutePath));
}

// 本来の作業フォルダの一番上を返す。
function mainWorkFolder() {
  return listWorkFolders()[0];
}

// 1つの場所を、Git が無視するか（つなぎはたどらない）。
//   git check-ignore -q は、無視されるなら 0、無視されないなら 1、失敗なら 128 などを返す。
//   名前の頭に ./ を付けるのは、: で始まる名前が、Git の特別な書き方として読まれないようにするため。
function ignoreStatusAt(place) {
  const folder = innermostWorkFolder(place);
  if (folder === null) return 'tracked';
  const rel = path.relative(folder, place).replace(/\\/g, '/');
  if (rel === '') return 'tracked'; // 作業フォルダの一番上そのもの
  const status = runGit(folder, ['check-ignore', '-q', '--', './' + rel]).status;
  if (status === 0) return 'ignored';
  return status === 1 ? 'tracked' : 'error';
}

// 絶対パスのファイルを、Git が無視するか。
//   書かれたままの場所と、つなぎをたどった本当の場所の、両方を見る。
//   片方だけだと、無視される名前のつなぎが外を指す形か、無視されない名前のつなぎが無視される場所を指す形を見落とす。
//   戻り値: 'ignored'（どちらかが無視される）、'error'（どちらかを調べられない）、
//   'tracked'（どちらも無視されない、またはどの作業フォルダにも入っていない）。
function ignoreStatus(absolutePath) {
  const real = resolveRealPath(absolutePath);
  const written = ignoreStatusAt(absolutePath);
  if (written !== 'tracked' || normalizeForCompare(real) === normalizeForCompare(absolutePath)) return written;
  return ignoreStatusAt(real);
}

// 絶対パスのファイルが、Git の記録に入っているか（今あるファイルか）。folder は、そのファイルが入っている作業フォルダ。
//   git ls-files --error-unmatch は、記録に入っていれば終了コード 0、入っていなければ 1 で終わる
//   （2026-12-26 に手元で測った。git 自身の異常、たとえばリポジトリでないときは 128 だった）。
//   「入っていない」と見なすのは 1 のときだけで、ほかは記録に入っているものとして扱う（止める側に倒す）。
function isTracked(folder, absolutePath) {
  return runGit(folder, ['ls-files', '--error-unmatch', '--', absolutePath], true).status !== 1;
}

module.exports = {
  normalizeForCompare, isInside, hasWindowsSpecialForm, resolveRealPath, toAbsolute,
  findWorkFolder, mainWorkFolder, ignoreStatus, isTracked,
};
