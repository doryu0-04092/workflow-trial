// 役の確かめを順番に回す仕組みの、Git の状態と差分を調べる部品。
// 存在理由: 「どのコミットの、どの差分を見るか」「範囲の外が変わっていないか」「壊す役が要るか」を、
// 役の報告ではなく機械で決めるため。どの部品も同じ答えになるように、1か所に置く。
// ここは調べて答えを返すだけで、止めるかどうかは呼ぶ側が決める。調べられないときは例外を投げ、呼ぶ側が止める側に倒す。

'use strict';

const path = require('path');
const fs = require('fs');
const { spawnSync } = require('child_process');
const { isInside, resolveRealPath } = require('./guard-paths.js');

// このスクリプトが入っている作業フォルダの一番上（.claude/hooks/ から2つ上）。
const SCRIPT_ROOT = path.resolve(__dirname, '..', '..');

// Git を1回呼ぶときの、時間の上限（ミリ秒）。差分の全体を読むこともあるので、ほかの守りより長くした（根拠のある数ではない）。
const GIT_TIMEOUT = 30000;

// 壊す役がテストを書ける置き場所。
const TEST_PLACES = ['src/test/unit/java/', 'src/test/integration/java/', 'src/test/e2e/java/'];

// 本番のコードの置き場所。
const MAIN_CODE = 'src/main/';

// ---------------------------------------------------------------
// Git を動かす
// ---------------------------------------------------------------

// 作業フォルダどうしで共有する Git の記録の場所。
//   ファイルを読むだけで求める（どの道具の前にも動く守りが、そのたびに Git を起動しなくて済むように）。
//   分けた作業フォルダでは、.git はファイルで、自分の記録の場所が書いてある。その中の commondir が、共有の記録を指す
//   （公式の資料: gitrepository-layout の gitdir と commondir）。
function commonDir() {
  const dot = path.join(SCRIPT_ROOT, '.git');
  if (fs.statSync(dot).isDirectory()) return resolveRealPath(dot);
  const found = /^gitdir: (.+?)\s*$/.exec(fs.readFileSync(dot, 'utf8'));
  if (found === null) throw new Error('Git の記録の場所を読めません');
  const own = path.resolve(SCRIPT_ROOT, found[1]);
  return resolveRealPath(path.resolve(own, fs.readFileSync(path.join(own, 'commondir'), 'utf8').trim()));
}

// 道具の場所（絶対パス）を PATH から探す。names は、試す名前の並び。見つからなければ例外を投げる。
//   名前だけで呼ぶと、Windows では今のフォルダに置いた同じ名前のものが先に動くことがある。
//   作業フォルダの中のものは、役が置けるので使わない。
function findTool(names) {
  const avoid = [SCRIPT_ROOT, path.dirname(commonDir())];
  for (const dir of (process.env.PATH || '').split(path.delimiter)) {
    if (!path.isAbsolute(dir) || avoid.some((folder) => isInside(folder, path.resolve(dir)))) continue;
    for (const name of names) {
      const candidate = path.join(path.resolve(dir), name);
      if (fs.existsSync(candidate) && fs.statSync(candidate).isFile()) return candidate;
    }
  }
  throw new Error('道具が見つかりません: ' + names[0]);
}

let gitPath = null;

// Git を1回呼ぶ。戻り値は spawnSync の結果。動かないときと時間切れのときは、例外を投げる。
//   GIT_ で始まる環境の変数は、別の記録を見せられるので渡さない。options.env で、要るものだけを足す。
//   core.fsmonitor=false は、設定で決めた外のプログラムを動かさない指定。core.quotepath=false は、日本語の名前をそのまま出す指定。
function runGit(folder, args, options = {}) {
  if (gitPath === null) gitPath = findTool(process.platform === 'win32' ? ['git.exe'] : ['git']);
  const env = Object.fromEntries(Object.entries(process.env).filter(([name]) => !/^GIT_/i.test(name)));
  const result = spawnSync(gitPath, ['-c', 'core.fsmonitor=false', '-c', 'core.quotepath=false', ...args], {
    cwd: folder,
    env: { ...env, ...options.env },
    encoding: options.binary ? 'buffer' : 'utf8',
    timeout: options.timeout || GIT_TIMEOUT,
    maxBuffer: 256 * 1024 * 1024,
    windowsHide: true,
  });
  if (result.error || result.status === null) throw new Error('Git を動かせません（' + args[0] + '）');
  return result;
}

// Git を呼んで、出力を返す。失敗で終わったら例外を投げる。
function git(folder, args, options) {
  const result = runGit(folder, args, options);
  if (result.status !== 0) throw new Error('Git の操作に失敗しました（' + args[0] + '）');
  return result.stdout;
}

// NUL で区切った一覧を、並びにする（-z の付いた出力の形）。
function splitNul(text) {
  return text.split('\0').filter((item) => item !== '');
}

// 名前（枝、HEAD、番号など）が指すコミットの番号。なければ null。
function resolveCommit(folder, name) {
  const result = runGit(folder, ['rev-parse', '--verify', '--quiet', '--end-of-options', name + '^{commit}']);
  return result.status === 0 ? result.stdout.trim() : null;
}

// 今のコミットの番号と、枝の名前（枝にいなければ null）。
function headOf(folder) {
  const commit = resolveCommit(folder, 'HEAD');
  if (commit === null) throw new Error('今のコミットを読めません');
  const branch = runGit(folder, ['symbolic-ref', '--quiet', 'HEAD']);
  return { commit, branch: branch.status === 0 ? branch.stdout.trim().replace(/^refs\/heads\//, '') : null };
}

// ---------------------------------------------------------------
// 差分
// ---------------------------------------------------------------

// 2つのコミットの分かれた元。
function mergeBase(folder, base, commit) {
  return git(folder, ['merge-base', base, commit]).trim();
}

// 変わったファイルの一覧。--no-renames は、名前を変えたファイルを、消した名前と足した名前の2つに分ける指定
// （範囲の外から、または外へ移したものを見落とさないため）。
function changedFiles(folder, from, to) {
  return splitNul(git(folder, ['diff', '--name-only', '-z', '--no-renames', '--no-ext-diff', from, to]));
}

// 直してよいファイルの一覧（allowed。/ で終わるものは、その下のすべて）にないものを返す。
function outsideFiles(files, allowed) {
  return files.filter((file) => !allowed.some((entry) => (entry.endsWith('/') ? file.startsWith(entry) : file === entry)));
}

// 作業フォルダの、まだコミットしていない変更を { code, file } の並びで返す。code は、git status の2文字の印（?? は、記録にない新しいファイル）。
function uncommittedFiles(folder) {
  return splitNul(git(folder, ['status', '--porcelain=v1', '-z', '--untracked-files=all', '--no-renames']))
    .map((entry) => ({ code: entry.slice(0, 2), file: entry.slice(3) }));
}

// src/test/ の下の、記録に入っていないもの（Git が無視するものも含む。フォルダごとのものは、フォルダの名前だけ）。
function leftoverTests(folder) {
  return splitNul(git(folder, ['ls-files', '--others', '--directory', '--no-empty-directory', '-z', '--', 'src/test/']));
}

// 比べる元（base。合わせる先の枝の番号）からの差分について、判定に要ることをまとめる。
//   at: 見るコミットと枝。渡さなければ、作業フォルダの今のもの。
function factsOf(folder, base, at = headOf(folder)) {
  const { commit, branch } = at;
  const from = mergeBase(folder, base, commit);
  const files = changedFiles(folder, from, commit);
  return {
    folder, commit, branch, from, files,
    changesMainCode: files.some((file) => file.startsWith(MAIN_CODE)),
    breaker: needsBreaker(folder, from, commit),
  };
}

// ---------------------------------------------------------------
// 壊す役の要否
// ---------------------------------------------------------------

// package と import だけの行。
const IMPORT_LINE = /^(?:package|import(?:\s+static)?)\s+[\w.*$\s]+;$/;

// Java の中身から、package・import・コメント・空白だけの行を除いた、残りの行を返す。確かに読めないときは null。
//   文字列、文字、テキストブロック（"""）の中では、// や /* をコメントとして扱わない。テキストブロックの中の行は、空の行も残す。
//   コードの後ろにコメントが付いた行は、行の全体を残す（コメントだけの違いでも「変わった」とする。止める側に寄る）。
function codeLines(text) {
  // \u で始まる書き方は、引用符やコメントの記号も表せる。行の終わりが CR だけの形とともに、読めないものとする。
  if (/\\u/.test(text) || /\r(?!\n)/.test(text)) return null;
  const kept = [];
  let state = 'code'; // code、comment（/* の中）、text（テキストブロック）、string、char
  for (const line of text.split(/\r?\n/)) {
    let code = '';
    let hasString = state === 'text';
    for (let i = 0; i < line.length; i++) {
      const isTriple = line.startsWith('"""', i);
      if (state === 'comment') {
        if (line.startsWith('*/', i)) {
          state = 'code';
          i++;
        }
      } else if (state !== 'code') {
        if (line[i] === '\\') {
          i++; // 次の1文字は、終わりの印ではない
        } else if (state === 'text') {
          if (isTriple) {
            state = 'code';
            i += 2;
          }
        } else if (line[i] === (state === 'string' ? '"' : "'")) {
          state = 'code';
        }
      } else if (line.startsWith('//', i)) {
        break;
      } else if (line.startsWith('/*', i)) {
        state = 'comment';
        i++;
      } else if (line[i] === '"' || line[i] === "'") {
        hasString = true;
        if (isTriple) {
          state = 'text';
          i += 2;
        } else {
          state = line[i] === '"' ? 'string' : 'char';
        }
      } else {
        code += line[i];
      }
    }
    if (state === 'string' || state === 'char') return null; // 行の中で閉じていない
    const own = code.trim();
    if (hasString || (own !== '' && !IMPORT_LINE.test(own))) kept.push(line);
  }
  return state === 'code' ? kept : null;
}

// 記録の中の1つの中身を、文字として読む。UTF-8 でなければ null。
function readBlob(folder, id) {
  try {
    // fatal: true は、読めない文字を別の文字に置き換えずに、例外にする指定。
    return new TextDecoder('utf-8', { fatal: true }).decode(git(folder, ['cat-file', 'blob', id], { binary: true }));
  } catch (e) {
    return null;
  }
}

// 本番のコードの変更から、壊す役が要るかを決める。見分けられないものは、すべて「要る」にする。
//   戻り値: { needed: 要るか, moveOnly: 移動だけか, reason: 理由 }
function needsBreaker(folder, from, to) {
  const need = (reason) => ({ needed: true, moveOnly: false, reason });
  // --raw -z の形: 「:前の種類 後の種類 前の中身の番号 後の中身の番号 印」の次に、名前（名前の変更なら、前と後の2つ）が続く。
  const tokens = splitNul(git(folder, ['diff', '--raw', '-z', '-M', '--no-abbrev', '--no-ext-diff', from, to, '--', MAIN_CODE]));
  if (tokens.length === 0) return { needed: false, moveOnly: false, reason: '本番のコードは変わっていない' };
  for (let i = 0; i < tokens.length;) {
    const [oldMode, newMode, oldId, newId, status] = tokens[i].slice(1).split(' ');
    const isRename = status[0] === 'R';
    const names = tokens.slice(i + 1, i + (isRename ? 3 : 2));
    i += isRename ? 3 : 2;
    const shown = names[names.length - 1];
    if (!isRename && status[0] !== 'M') return need('足したか消したファイルがある: ' + shown);
    if (!names.every((name) => name.endsWith('.java'))) return need('Java でないファイルが変わった: ' + shown);
    // 100 で始まるのが、ふつうのファイル（つなぎなどを除く）。
    if (![oldMode, newMode].every((mode) => mode.startsWith('100'))) return need('ふつうのファイルでないものが変わった: ' + shown);
    const [before, after] = [oldId, newId].map((id) => {
      const text = readBlob(folder, id);
      return text === null ? null : codeLines(text);
    });
    if (before === null || after === null) return need('中身を確かに読めないファイルがある: ' + shown);
    if (before.join('\n') !== after.join('\n')) return need('中身が変わった: ' + shown);
  }
  return { needed: false, moveOnly: true, reason: '移動とコメントなどの変更だけ' };
}

module.exports = {
  SCRIPT_ROOT, TEST_PLACES, MAIN_CODE,
  commonDir, findTool, runGit, git, splitNul, resolveCommit, headOf,
  mergeBase, changedFiles, outsideFiles, uncommittedFiles, leftoverTests, factsOf, codeLines, needsBreaker,
};
