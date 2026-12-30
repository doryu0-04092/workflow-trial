// 壊す役（breaker）の操作を、決めた範囲に限る hook のスクリプト。
// 存在理由: 壊す役は、テストのファイルを書いてテストを流すが、それ以外のファイルを書いたり、
// 読むだけでもテストを流すものでもないコマンドを動かしたりしてはいけない。その境目を、操作の前に機械で確かめる。
// Claude Code は、壊す役が道具を使う前に、このスクリプトを呼ぶ（PreToolUse）。
// 標準入力に JSON が渡される。終了コード 2 で終わると、その操作は実行されず、標準エラーの文が理由として伝わる。
// このスクリプトは、操作を実行しない。中身を調べて、通すか止めるかを決めるだけである。
//
// 通すのは次のものだけで、ほかはすべて止める。
//   書けるファイル: 動いている作業フォルダの、テストのコードの置き場所（src/test/unit/java/、src/test/integration/java/、
//     src/test/e2e/java/）の下の、名前に Breaker を含む Java のファイル。
//     Git の記録に入っているファイルは書き換えられない（自分が書いた、まだ記録に入っていないファイルは、書き直せる）
//   使えるコマンド: 単体と結合のテストを流す形（./mvnw … test。付けられる指定は -B、-ntp、-q、-Dtest=名前 だけ）と、
//     読むだけのもの（read-only-bash.js が通すもの）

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

// 作業フォルダとパスの見分け方。読み込みに失敗しても止まるように、上の受け皿のあとで読み込む。
const guardPaths = require('./guard-paths.js');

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

// 壊す役がテストを書ける置き場所（テスト計画書の、テストの段と置き場所の対応）。
//   共通の部品（src/test/support）とテストの設定（src/test/resources）は、ほかのテストの動きを変えられるので入れない。
const WRITABLE_TEST_ROOTS = ['unit', 'integration', 'e2e'];

// 書き先が、作業のフォルダの src/test/（unit か integration か e2e）/java の下にあるかを確かめる。
//   終わりに / を付けて比べるのは、名前の頭だけが同じ別のフォルダ（javaX など）を通さないため。
function isUnderTestJava(projectDir, absolutePath) {
  const target = guardPaths.normalizeForCompare(absolutePath);
  return WRITABLE_TEST_ROOTS.some((root) =>
    target.startsWith(guardPaths.normalizeForCompare(path.resolve(projectDir, 'src', 'test', root, 'java')) + '/'));
}

// Write と Edit の書き先を確かめる。
//   projectDir は、壊す役が動いている作業フォルダの一番上（分けた作業フォルダのこともある）。書けるのは、その中だけ。
//   cwd は、壊す役が動いているフォルダ。相対の書き方は、これを基準に読む。
function checkWrite(projectDir, cwd, toolInput) {
  const filePath = toolInput && toolInput.file_path;
  if (typeof filePath !== 'string' || filePath === '' || filePath.includes('\0')) {
    block('書き先のパスを読めませんでした');
  }
  if (guardPaths.hasWindowsSpecialForm(filePath)) {
    block('この書き方のパスには書けません（' + filePath + '）');
  }
  if (!/\.java$/i.test(filePath)) {
    block('書けるのは Java のファイル（.java）だけです（' + filePath + '）');
  }
  const absolutePath = guardPaths.resolveRealPath(path.resolve(cwd, filePath));
  // 中に別の作業フォルダがあるときに、その中を自分のフォルダと取り違えないように、いちばん内側の作業フォルダでも確かめる。
  if (!isUnderTestJava(projectDir, absolutePath) || guardPaths.findWorkFolder(absolutePath) !== projectDir) {
    block('書けるのは、作業のフォルダの src/test/unit/java、src/test/integration/java、src/test/e2e/java の下だけです（' + filePath + '）');
  }
  // 壊す役のテストは、ファイルの名前に Breaker を含める決まり（breaker.md）。
  //   存在理由: テストの側に本番と同じ名前のクラスを置くと、テストを流すときに本番の代わりに読まれ、
  //   壊れているのに通ったように見えることがあるため。名前は、本当の場所に直したあとのファイル名
  //   （path.basename。フォルダの名前は含まない）で、大文字と小文字も区別して確かめる。
  if (!path.basename(absolutePath).includes('Breaker')) {
    block('書けるのは、ファイルの名前に Breaker を含むテストだけです（' + filePath + '）');
  }
  if (fs.existsSync(absolutePath) && guardPaths.isTracked(projectDir, absolutePath)) {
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

  // 作業のフォルダ。入力の cwd（壊す役が動いているフォルダ）が入っている、いちばん内側の作業フォルダにする。
  //   CLAUDE_PROJECT_DIR は、分けた作業フォルダで動くときも本来の作業フォルダを指すので使わない（2026-12-28 に手元で見た）。
  if (typeof data.cwd !== 'string' || !path.isAbsolute(data.cwd)) block('作業のフォルダが分かりませんでした');
  const projectDir = guardPaths.findWorkFolder(data.cwd);
  if (projectDir === null) block('壊す役が動けるのは、このリポジトリの作業フォルダの中だけです');

  const toolName = data.tool_name;
  if (toolName === 'Write' || toolName === 'Edit') checkWrite(projectDir, data.cwd, data.tool_input);
  if (toolName === 'Bash') checkBash(input, data.tool_input);
  // 登録の matcher は Bash|Write|Edit なので、ほかの道具はここに来ない。来たら、止める側に倒す。
  block('想定していない道具です（' + String(toolName) + '）');
});
