/*
 * 役割: 画面のプログラムの単体のテストを、手元でも CI でも同じ形で流す(npm test の中身)。
 * 存在理由: node の初めの動きでは、テストのファイルが1つもなくても、中にテストが1つもないファイルが
 * あっても、成功で終わる。どちらも失敗(終了の番号が0でない)にして、何も確かめていないのに通ることを防ぐ。
 * あわせて、本番の画面のプログラムの通った分岐の割合を表示する(合否には使わない)。
 */
"use strict";

const fs = require("node:fs");
const path = require("node:path");
const { run } = require("node:test");
const { spec } = require("node:test/reporters");

const repositoryRoot = path.resolve(__dirname, "../../../..");

// 流すテストは、このフォルダの直下の、名前が .test.js で終わるファイル
const files = fs.readdirSync(__dirname)
  .filter((name) => name.endsWith(".test.js"))
  .sort()
  .map((name) => path.join(__dirname, name));

if (files.length === 0) {
  console.error("テストのファイル(*.test.js)が1つもありません: " + __dirname);
  process.exit(1);
}

// ファイルごとの、実際に流れたテストの件数
const counts = new Map(files.map((file) => [file, 0]));

// cwd をリポジトリのいちばん上にするのは、割合を数える対象(src/main/ の下)が、その下に入るようにするため
const stream = run({
  files: files,
  cwd: repositoryRoot,
  coverage: true,
  coverageIncludeGlobs: ["src/main/resources/static/js/**"]
});

// 飛ばしたもの(skip)と、あとで書くもの(todo)は数えない。
// テストのないファイルは、ファイルの名前そのものが1件の成功として届くので、それも数えない。
// describe のまとまり(suite)も、中が空でも1件の成功として届くので数えない(中のテストは、それぞれ届く)
function count(data) {
  const file = data.file === undefined ? undefined : path.resolve(repositoryRoot, data.file);
  const isFileItself = file !== undefined && path.resolve(repositoryRoot, data.name) === file;
  const isSuite = data.details !== undefined && data.details.type === "suite";
  if (counts.has(file) && !isFileItself && !isSuite && data.skip === undefined && data.todo === undefined) {
    counts.set(file, counts.get(file) + 1);
  }
}

stream.on("test:pass", count);
stream.on("test:fail", (data) => {
  process.exitCode = 1;
  count(data);
});

stream.on("end", () => {
  const empty = files.filter((file) => counts.get(file) === 0);
  if (empty.length > 0) {
    console.error("テストが1件も流れなかったファイルがあります: "
      + empty.map((file) => path.basename(file)).join(", "));
    process.exitCode = 1;
  }
});

stream.compose(spec).pipe(process.stdout);
