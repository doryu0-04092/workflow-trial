/*
 * 役割: 層の決まりのテスト(テスト計画書の T-2)。
 * 存在理由: 呼ぶ向き(コントローラー → サービス → リポジトリの一方向)が崩れたら、CI で失敗にするため。
 */
package com.example.expense;

import static com.tngtech.archunit.lang.syntax.ArchRuleDefinition.classes;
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
            // 実装がない層は調べない(テストを行わない)のが、正式な形(テスト計画書の K-4)。
            // 置き場所の名前を間違えて、層ができたのに調べないまま通ることは、
            // 下の CLASSES_ARE_IN_DECIDED_PACKAGES で防ぐ
            .withOptionalLayers(true)
            .layer("Controller").definedBy("com.example.expense.controller..")
            .layer("Service").definedBy("com.example.expense.service..")
            .layer("Repository").definedBy("com.example.expense.repository..")
            .whereLayer("Controller").mayNotBeAccessedByAnyLayer()
            .whereLayer("Service").mayOnlyBeAccessedByLayers("Controller")
            .whereLayer("Repository").mayOnlyBeAccessedByLayers("Service");

    /**
     * 本番のクラスは、3つの層と設定の置き場所にだけ置く(例外は起動のクラス)。
     * ほかの場所に置くと上の層の決まりが調べないので、置いた時点で失敗にする。
     * エンティティ、受け渡し用のクラス、メール送信の部品、ジョブの入口、利用する人の登録の置き場所は、
     * それを作る機能の Issue で決めて、この決まりに足す(層に入れる場合は足さない)。
     */
    // 「すべてのクラスは、どれかに当てはまる」の形にして、調べる対象が空にならないようにしている
    @ArchTest
    static final ArchRule CLASSES_ARE_IN_DECIDED_PACKAGES = classes()
            .should().resideInAnyPackage(
                    "com.example.expense.controller..",
                    "com.example.expense.service..",
                    "com.example.expense.repository..",
                    "com.example.expense.config..")
            .orShould().be(ExpenseApplication.class);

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
