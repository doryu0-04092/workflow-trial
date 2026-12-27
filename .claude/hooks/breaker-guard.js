// 壊す役（breaker）の操作を、決めた範囲に限る hook のスクリプト。
// 存在理由: 壊す役は、テストのファイルを書いてテストを流すが、それ以外のファイルを書いたり、
// 読むだけでもテストを流すものでもないコマンドを動かしたりしてはいけない。その境目を、操作の前に機械で確かめる。
// Claude Code は、壊す役が道具を使う前に、このスクリプトを呼ぶ（PreToolUse）。
// 標準入力に JSON が渡される。終了コード 2 で終わると、その操作は実行されず、標準エラーの文が理由として伝わる。
// このスクリプトは、操作を実行しない。中身を調べて、通すか止めるかを決めるだけである。

// 'use strict' は、うっかりした書き方（宣言のない変数など）を、その場で誤りにする JavaScript の指定。
'use strict';

const path = require('path');
const fs = require('fs');
const { spawnSync } = require('child_process');

// 捕まえていない例外や、処理されなかった Promise の失敗で、止める側に倒すための受け皿。
// Claude Code は、終了コードが 2 のときだけ操作を止める。想定外の例外で node が落ちると終了コードは 1 になり、
// 操作が止まらずに通ってしまう。そこで、どんな異常でも、理由を出して終了コード 2 で終わるようにする。
function failClosed(error) {
  const message = error && error.message ? error.message : String(error);
  console.error('hook の中で想定外の異常が起きたため、止めました: ' + message);
  process.exit(2);
}
process.on('uncaughtException', failClosed);
process.on('unhandledRejection', failClosed);

// 止める理由を標準エラーに書いて、終了コード 2 で終わる。
function block(reason) {
  console.error('止めました（壊す役の守り）: ' + reason);
  process.exit(2);
}

// 単体と結合のテストを流すコマンドの形。この形に丸ごと当たるものだけを、テストを流すコマンドとして通す。
//   ./mvnw のあとに、-B（対話しない）・-ntp（取得の進み具合を出さない）・-q（出力を減らす）・
//   -Dtest=名前（流すテストを絞る）のどれかを0個以上と、ゴールの test を1つだけ置ける。
//   -Dtest= の値に使える文字は、英数字と _ # . , だけ（シェルの特別な文字や空白を入れさせないため）。
//   ^ と $ は文面の先頭と末尾の意味。&& ; | > や、-f（別の設定のファイルを使う）、ほかのゴールが入ると当たらない。
const OPTION = '(?: (?:-B|-ntp|-q|-Dtest=[A-Za-z0-9_#.,]+))';
const MAVEN_TEST = new RegExp('^\\./mvnw' + OPTION + '* test' + OPTION + '*$');

// 書き先のパスを、比べやすい形にそろえる。
//   作業のフォルダを基準にした絶対パスにし（.. もここで解く）、区切りを / にそろえる。
//   Windows では大文字と小文字を区別しないので、小文字にそろえる。
function normalizeForCompare(p) {
  const unified = p.replace(/\\/g, '/');
  return process.platform === 'win32' ? unified.toLowerCase() : unified;
}

// 壊す役がテストを書ける置き場所（テスト計画書の、テストの段と置き場所の対応）。
//   共通の部品（src/test/support）とテストの設定（src/test/resources）は、ほかのテストの動きを変えられるので入れない。
const WRITABLE_TEST_ROOTS = ['unit', 'integration', 'e2e'];

// 書き先が、作業のフォルダの src/test/（unit か integration か e2e）/java の下にあるかを確かめる。
//   終わりに / を付けて比べるのは、名前の頭だけが同じ別のフォルダ（javaX など）を通さないため。
function isUnderTestJava(projectDir, absolutePath) {
  const target = normalizeForCompare(absolutePath);
  return WRITABLE_TEST_ROOTS.some((root) =>
    target.startsWith(normalizeForCompare(path.resolve(projectDir, 'src', 'test', root, 'java')) + '/'));
}

// 本物の Git の場所（絶対パス）を、PATH から探して返す。見つからなければ null を返す。
//   存在理由: Windows では、コマンドの名前だけ（'git'）で呼ぶと、PATH より先に、今のフォルダや
//   cwd に置いた同じ名前のファイルが動くことがある（2026-12-26 に手元で測った。環境の変数
//   NoDefaultCurrentDirectoryInExePath がないときは、作業のフォルダに置いた偽物の git.exe が動いた）。
//   そこで、PATH の中の絶対パスのフォルダだけを順に見て、作業のフォルダの外にある git を絶対パスで使う。
//   相対の書き方（. など）のフォルダと、作業のフォルダの中のフォルダは、壊す役が物を置けるので使わない。
function findRealGit(projectDir) {
  const exeName = process.platform === 'win32' ? 'git.exe' : 'git';
  const projectBase = normalizeForCompare(path.resolve(projectDir)) + '/';
  const dirs = (process.env.PATH || '').split(path.delimiter);
  for (const dir of dirs) {
    if (dir === '' || !path.isAbsolute(dir)) continue;
    const resolvedDir = path.resolve(dir);
    if ((normalizeForCompare(resolvedDir) + '/').startsWith(projectBase)) continue;
    const candidate = path.join(resolvedDir, exeName);
    try {
      if (fs.statSync(candidate).isFile()) return candidate;
    } catch (e) {
      // そのフォルダには git がない（または読めない）。次のフォルダを見る。
    }
  }
  return null;
}

// ファイルが Git の記録に入っているか（今あるテストか）を確かめる。
//   git ls-files --error-unmatch は、記録に入っていれば終了コード 0、入っていなければ 1 で終わる
//   （2026-12-26 に手元で測った。git 自身の異常、たとえばリポジトリでないときは 128 だった）。
//   git が動かない、時間切れ、0 と 1 のほかの終わり方など、確かめられないときは、
//   記録に入っているものとして扱う（止める側に倒す）。「入っていない」と見なすのは 1 のときだけ。
//   本物の Git が見つからないときは、確かめられないので止める。
function isTrackedByGit(projectDir, absolutePath) {
  const gitPath = findRealGit(projectDir);
  if (gitPath === null) block('本物の Git が見つからないため、今あるテストかを確かめられません');
  // GIT_LITERAL_PATHSPECS=1 は、渡した名前の中の [ ] * ? などを「型」として読ませず、
  // 書いたとおりの文字として読ませる Git の指定（公式の資料: git の ENVIRONMENT VARIABLES）。
  // 存在理由: 型として読まれると、記録にない新しいファイルの名前（例: a[bc].java）が、
  // 記録にある別のファイル（ab.java）に当たり、今あるテストと誤って見なされるため（2026-12-26 に手元で測った）。
  const result = spawnSync(gitPath, ['ls-files', '--error-unmatch', '--', absolutePath], {
    env: Object.assign({}, process.env, { GIT_LITERAL_PATHSPECS: '1' }),
    cwd: projectDir,
    encoding: 'utf8',
    timeout: 10000,
  });
  if (result.error || result.status === null) return true;
  if (result.status === 1) return false;
  return true;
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
//   （ないパスには使えないので、上へたどる）。大文字と小文字を変えて今あるテストを指す形も、ここで本当の名前に戻る。
function resolveRealPath(absolutePath) {
  let existing = absolutePath;
  const rest = [];
  while (!fs.existsSync(existing)) {
    const parent = path.dirname(existing);
    if (parent === existing) break; // ドライブの根まで来た。
    rest.unshift(path.basename(existing));
    existing = parent;
  }
  return path.join(fs.realpathSync.native(existing), ...rest);
}

// Write と Edit の書き先を確かめる。
function checkWrite(projectDir, toolInput) {
  const filePath = toolInput && toolInput.file_path;
  if (typeof filePath !== 'string' || filePath === '' || filePath.includes('\0')) {
    block('書き先のパスを読めませんでした');
  }
  if (hasWindowsSpecialForm(filePath)) {
    block('この書き方のパスには書けません（' + filePath + '）');
  }
  if (!/\.java$/i.test(filePath)) {
    block('書けるのは Java のファイル（.java）だけです（' + filePath + '）');
  }
  const absolutePath = resolveRealPath(path.resolve(projectDir, filePath));
  if (!isUnderTestJava(fs.realpathSync.native(projectDir), absolutePath)) {
    block('書けるのは、作業のフォルダの src/test/unit/java、src/test/integration/java、src/test/e2e/java の下だけです（' + filePath + '）');
  }
  // 壊す役のテストは、ファイルの名前に Breaker を含める決まり（breaker.md）。
  //   存在理由: テストの側に本番と同じ名前のクラスを置くと、テストを流すときに本番の代わりに読まれ、
  //   壊れているのに通ったように見えることがあるため。名前は、本当の場所に直したあとのファイル名
  //   （path.basename。フォルダの名前は含まない）で、大文字と小文字も区別して確かめる。
  if (!path.basename(absolutePath).includes('Breaker')) {
    block('書けるのは、ファイルの名前に Breaker を含むテストだけです（' + filePath + '）');
  }
  if (fs.existsSync(absolutePath) && isTrackedByGit(projectDir, absolutePath)) {
    block('今あるテストは書き換えられません。新しいファイルに書いてください（' + filePath + '）');
  }
  process.exit(0);
}

// Bash のコマンドを確かめる。
//   テストを流すコマンドの形に丸ごと当たれば通す。
//   それ以外は、検証役と同じ読むだけの守り（read-only-bash.js）に同じ入力を渡し、その判定に従う
//   （read-only-bash.js の中身は変えずに使うため、別の node として呼ぶ）。
function checkBash(rawInput, toolInput) {
  const command = toolInput && toolInput.command;
  if (typeof command !== 'string') block('コマンドを読めませんでした');
  if (MAVEN_TEST.test(command)) process.exit(0);

  const readOnly = spawnSync(process.execPath, [path.join(__dirname, 'read-only-bash.js')], {
    input: rawInput,
    encoding: 'utf8',
    timeout: 10000,
  });
  if (readOnly.error || readOnly.status === null) {
    block('読むだけの守りを動かせませんでした');
  }
  if (readOnly.status === 0) process.exit(0);
  // 読むだけの守りが止めた理由を、そのまま伝える。0 と 2 のほかの終わり方も止める側に倒す。
  block((readOnly.stderr || '').trim() || '読むだけのコマンドに限っています');
}

// 入力を読む。10 秒たっても読み終わらないときは、止める側に倒す。
let input = '';
const timer = setTimeout(() => block('hook の入力が時間内に届きませんでした'), 10000);
process.stdin.setEncoding('utf8');
process.stdin.on('error', (e) => block('hook の入力を読めませんでした: ' + e.message));
process.stdin.on('data', (chunk) => { input += chunk; });
process.stdin.on('end', () => {
  clearTimeout(timer);
  let data;
  try {
    data = JSON.parse(input);
  } catch (e) {
    block('hook の入力を読めませんでした');
  }
  if (!data || typeof data !== 'object') block('hook の入力の形が違います');

  // 作業のフォルダ。Claude Code が渡す CLAUDE_PROJECT_DIR を使い、なければ入力の cwd を使う。
  const projectDir = process.env.CLAUDE_PROJECT_DIR || data.cwd;
  if (typeof projectDir !== 'string' || projectDir === '') block('作業のフォルダが分かりませんでした');

  const toolName = data.tool_name;
  if (toolName === 'Write' || toolName === 'Edit') checkWrite(projectDir, data.tool_input);
  if (toolName === 'Bash') checkBash(input, data.tool_input);
  // 登録の matcher は Bash|Write|Edit なので、ほかの道具はここに来ない。来たら、止める側に倒す。
  block('想定していない道具です（' + String(toolName) + '）');
});
