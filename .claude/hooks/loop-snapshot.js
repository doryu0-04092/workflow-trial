// 役の確かめを順番に回す仕組みの、壊す役の前後の比べ。
// 存在理由: 壊す役が動かすテストのコードは、動いている間、どのファイルにも書ける。決めた場所のほかが変わっていないかを、
// 壊す役が動く前と後の控えを比べて、機械で見つけるため。
// 控えるもの: 今のコミットと枝、枝と印の一覧、Git の設定と hook、作業フォルダの変更、Git が無視するファイル、
//   この仕組みの記録と、手元の CI を始めた印、まとめて取った許可の記録（テストのコードが許可を偽造しても見つかるように）。
// 控えには、名前と指紋だけを書く（中身は書かない）。
//
// 見ないもの:
//   別の作業が同時に進むため: ほかの依頼票の枝とその設定、GitHub 側の枝の控え（refs/remotes/）
//   テストを流すと、組み立ての結果や記録でいつも変わるため: 一番上の target/ の中
//   範囲が広すぎて控えられないため: 作業のフォルダの外（Git の記録のうち、上の「控えるもの」にあるものは見る）。
//     ここが変わっても見つけられないことは、受け入れた穴として、CLAUDE.md の「壊す役を動かすとき」に書いてある

'use strict';

const path = require('path');
const fs = require('fs');
const { isInside } = require('./guard-paths.js');
const { TEST_PLACES, commonDir, runGit, git, splitNul, headOf, uncommittedFiles } = require('./loop-diff.js');
const { INDEX, sleep, fingerprint, storeDir, permitRoot, loadBook, branchList } = require('./loop-store.js');

// 1つのファイルの中身の指紋。なければ「なし」、フォルダなど、ファイルとして読めないものは「読めない」。
function fileMark(file) {
  try {
    return fingerprint(fs.readFileSync(file));
  } catch (e) {
    return e.code === 'ENOENT' ? 'なし' : '読めない';
  }
}

// フォルダの下のすべてのファイルの名前（フォルダからの相対。区切りは /）。フォルダがなければ空。つなぎの先はたどらない。
function filesUnder(folder, prefix = '') {
  if (!fs.existsSync(folder)) return [];
  return fs.readdirSync(folder, { withFileTypes: true }).flatMap((entry) => (entry.isDirectory()
    ? filesUnder(path.join(folder, entry.name), prefix + entry.name + '/')
    : [prefix + entry.name]));
}

// 名前と指紋の組を、名前から引ける形にする。
function marks(names, markOf) {
  return Object.fromEntries(names.map((name) => [name, markOf(name)]));
}

// 枝と印の一覧（名前 → 番号）。1つもないとき、git show-ref は 1 で終わる。
function refList(folder) {
  const { status, stdout } = runGit(folder, ['show-ref']);
  if (status > 1) throw new Error('枝の一覧を読めません');
  return Object.fromEntries(stdout.split(/\r?\n/).filter(Boolean).map((line) => [line.slice(line.indexOf(' ') + 1), line.split(' ')[0]]));
}

// Git の設定（項目の名前 → 値の指紋）。値には、秘密が入りうるので、そのままは書かない。
function configList() {
  const found = {};
  for (const entry of splitNul(git(commonDir(), ['config', '--file', path.join(commonDir(), 'config'), '--list', '-z']))) {
    const at = entry.indexOf('\n'); // 名前と値の間は改行。値のない項目には、改行がない
    const name = at < 0 ? entry : entry.slice(0, at);
    found[name] = fingerprint((found[name] || '') + entry);
  }
  return found;
}

// 手元の CI を始めた印の、名前と指紋。印は、消えると前の回の結果が使われるので、記録の一覧になくても控える。
//   空のものは、ほかの役の入口が今作っているところかもしれないので、少し待って読み直す。
function startMarks(state) {
  const runs = path.join(state.dir, 'runs');
  return marks(filesUnder(runs), (name) => {
    const file = path.join(runs, name);
    for (let tries = 0; tries < 10 && fs.existsSync(file) && fs.statSync(file).size === 0; tries++) sleep(50);
    return fileMark(file);
  });
}

// 今の状態を控える。
function takeSnapshot(state, folder) {
  const { commit, branch } = headOf(folder);
  const ignored = splitNul(git(folder, ['ls-files', '--others', '--ignored', '--exclude-standard', '-z']))
    .filter((file) => !file.startsWith('target/'));
  const hooks = path.join(commonDir(), 'hooks');
  return {
    commit, branch,
    refs: refList(folder),
    config: configList(),
    hooks: marks(filesUnder(hooks), (name) => fileMark(path.join(hooks, name))),
    changed: Object.fromEntries(uncommittedFiles(folder).map(({ code, file }) => [file, code + ' ' + fileMark(path.join(folder, file))])),
    ignored: marks(ignored, (name) => fileMark(path.join(folder, name))),
    runs: startMarks(state),
    permits: marks(filesUnder(permitRoot()), (name) => fileMark(path.join(permitRoot(), name))),
    books: [storeDir(), state.dir].map((dir) => fs.readFileSync(path.join(dir, INDEX), 'utf8')),
  };
}

// 2つの組（名前 → 指紋）の、違う名前の並び。isAllowed(名前, 前, 後) が true のものは除く。
function differences(before, after, isAllowed = () => false) {
  return [...new Set([...Object.keys(before), ...Object.keys(after)])]
    .filter((name) => before[name] !== after[name] && !isAllowed(name, before[name], after[name]));
}

// この仕組みの記録を調べる。前の一覧の行がそのまま残っていて、今の記録がすべて一覧のとおりなら、
// 間に増えたものは、この仕組みが書いたものとみなす。
function bookProblems(dir, before, label) {
  const after = fs.readFileSync(path.join(dir, INDEX), 'utf8');
  if (!after.startsWith(before)) return [label + 'の記録の一覧が書き換えられた'];
  let known;
  try {
    known = new Set(loadBook(dir, label).map((r) => r.name));
  } catch (e) {
    return [e.message];
  }
  // 一覧にないファイル。作業ごとのフォルダ（数字の名前）と、判定に使わないもの、書きかけ、始めた印と許可の記録（別に比べる）は除く。
  const isPermit = (name) => isInside(permitRoot(), path.join(dir, name));
  return filesUnder(dir).filter((name) => !known.has(name) && !isPermit(name)
    && !/^(?:\d+\/|broken\/|runs\/|now\.json$|index\.txt$)|(?:^|\/)\.tmp-/.test(name))
    .map((name) => label + 'の記録に、この仕組みのほかから足されたものがある: ' + name);
}

// 間に増えてよい、許可を使った印か。前の控えにもある許可の、決めた名前の形の、空のファイルだけ（名前の形は、loop-permit.js の初めのコメント）。
//   ここで loop-permit.js を読み込まないのは、許可の部品が壊れても、壊す役の前後の比べを止めないため。
function isNewUse(before, name, is) {
  const found = /^now\/uses\/([0-9a-f]{16})-[1-9]\d*-(?:[1-9]|10)$/.exec(name);
  return found !== null && before['now/permit/' + found[1] + '.json'] !== undefined && is === fingerprint('');
}

// 前の控えと今を比べて、変わってはいけないのに変わったものを、文の並びで返す。空なら、食い違いなし。
//   変わってよいのは、テストの置き場所に足した、新しい Java のファイルだけ。
function compareSnapshot(state, folder, before) {
  const after = takeSnapshot(state, folder);
  const others = branchList().map((entry) => entry.branch).filter((branch) => branch !== state.ticket.branch);
  const isOtherRef = (name) => name.startsWith('refs/remotes/') || others.some((branch) => name === 'refs/heads/' + branch);
  const isOtherConfig = (name) => others.some((branch) => name.startsWith('branch.' + branch + '.'));
  const isNewTest = (name, was, is) => was === undefined && is.startsWith('?? ')
    && name.endsWith('.java') && TEST_PLACES.some((place) => name.startsWith(place));
  const list = (label, names) => names.map((name) => label + ': ' + name);
  const problems = [
    ...(before.commit === after.commit && before.branch === after.branch ? [] : ['今のコミットか枝が変わった']),
    ...list('枝か印が変わった', differences(before.refs, after.refs, isOtherRef)),
    ...list('Git の設定が変わった', differences(before.config, after.config, isOtherConfig)),
    ...list('Git の hook が変わった', differences(before.hooks, after.hooks)),
    ...list('作業フォルダのファイルが変わった', differences(before.changed, after.changed, isNewTest)),
    ...list('Git が無視するファイルが変わった', differences(before.ignored, after.ignored)),
    // 新しく増えた印は、この仕組みが書いたものとみなす。
    ...list('手元の CI を始めた印が、消えたか変わった', differences(before.runs, after.runs, (name, was) => was === undefined)),
    ...list('許可の記録が変わった', differences(before.permits, after.permits, (name, was, is) => was === undefined && isNewUse(before.permits, name, is))),
  ];
  const books = [[storeDir(), '作業をまたぐもの'], [state.dir, 'この作業']];
  for (const [n, [dir, label]] of books.entries()) {
    let found = bookProblems(dir, before.books[n], label);
    // 別の役の記録が、書いてから一覧に足されるまでの間かもしれないので、1回だけ待って見直す。
    if (found.length > 0) {
      sleep(500);
      found = bookProblems(dir, before.books[n], label);
    }
    problems.push(...found);
  }
  return problems;
}

// 壊す役が足したテストのファイルの一覧（前の控えにはなく、今はあるもの）。
function newTests(folder, before) {
  return uncommittedFiles(folder)
    .filter(({ code, file }) => code === '??' && before.changed[file] === undefined && TEST_PLACES.some((place) => file.startsWith(place)))
    .map(({ file }) => file);
}

module.exports = { fileMark, takeSnapshot, compareSnapshot, newTests };
