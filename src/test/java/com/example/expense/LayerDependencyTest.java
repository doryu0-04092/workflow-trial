/*
 * 役割: 層の決まりのテスト(テスト計画書の T-2)。
 * 存在理由: 呼ぶ向き(コントローラー → サービス → リポジトリの一方向)が崩れたら、CI で失敗にするため。
 */
package com.example.expense;

import static com.tngtech.archunit.lang.syntax.ArchRuleDefinition.noClasses;
import static com.tngtech.archunit.library.Architectures.layeredArchitecture;

import com.tngtech.archunit.core.importer.ImportOption;
import com.tngtech.archunit.junit.AnalyzeClasses;
import com.tngtech.archunit.junit.ArchTest;
import com.tngtech.archunit.lang.ArchRule;

/** 本番のコード(テストは除く)の、層どうしの呼び方を確かめる。 */
// @AnalyzeClasses は調べるクラスの範囲の指定。@ArchTest を付けた値(決まり)を、1つずつテストとして動かす
@AnalyzeClasses(packages = "com.example.expense", importOptions = ImportOption.DoNotIncludeTests.class)
class LayerDependencyTest {

    /** コントローラー → サービス → リポジトリ の向きだけを許す。 */
    @ArchTest
    static final ArchRule LAYERS_ARE_CALLED_IN_ONE_DIRECTION = layeredArchitecture()
            // 層のクラスどうしの依存だけを調べる(起動のクラスや設定は、層に数えない)
            .consideringOnlyDependenciesInLayers()
            // 層のクラスがまだないので、今は空の層を許す。
            // コントローラー・サービス・リポジトリの3つの層がそろう最初の機能の Issue で、次の1行を外す。
            // 外さないと、下のパッケージ名が実際の置き場所と違っていても、何も調べないまま通る
            .withOptionalLayers(true)
            .layer("Controller").definedBy("com.example.expense.controller..")
            .layer("Service").definedBy("com.example.expense.service..")
            .layer("Repository").definedBy("com.example.expense.repository..")
            .whereLayer("Controller").mayNotBeAccessedByAnyLayer()
            .whereLayer("Service").mayOnlyBeAccessedByLayers("Controller")
            .whereLayer("Repository").mayOnlyBeAccessedByLayers("Service");

    /**
     * 層に数えないクラス(ジョブの入口、起動のときの登録など)からも、リポジトリを直接呼ばせない。
     * 上の決まりは層どうししか見ないので、その抜けをふさぐ。
     */
    @ArchTest
    static final ArchRule ONLY_SERVICES_USE_REPOSITORIES = noClasses()
            .that().resideOutsideOfPackages(
                    "com.example.expense.service..", "com.example.expense.repository..")
            .should().dependOnClassesThat().resideInAPackage("com.example.expense.repository..");
}
