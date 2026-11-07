package com.mockwallet.architecture;

import com.mockwallet.ledger.service.LedgerService;
import com.mockwallet.wallet.entity.Wallet;
import com.mockwallet.wallet.service.WalletService;
import com.tngtech.archunit.base.DescribedPredicate;
import com.tngtech.archunit.core.domain.JavaClass;
import com.tngtech.archunit.core.domain.JavaClasses;
import com.tngtech.archunit.core.domain.properties.HasName;
import com.tngtech.archunit.core.importer.ImportOption;
import com.tngtech.archunit.junit.AnalyzeClasses;
import com.tngtech.archunit.junit.ArchTest;
import com.tngtech.archunit.lang.ArchRule;
import com.tngtech.archunit.lang.EvaluationResult;
import org.springframework.data.repository.Repository;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.web.bind.annotation.RestController;

import java.util.List;

import static com.tngtech.archunit.base.DescribedPredicate.not;
import static org.assertj.core.api.Assertions.assertThat;
import static com.tngtech.archunit.core.domain.JavaClass.Predicates.resideInAPackage;
import static com.tngtech.archunit.lang.syntax.ArchRuleDefinition.classes;
import static com.tngtech.archunit.library.dependencies.SlicesRuleDefinition.slices;
import static com.tngtech.archunit.lang.syntax.ArchRuleDefinition.methods;
import static com.tngtech.archunit.lang.syntax.ArchRuleDefinition.noClasses;
import static com.tngtech.archunit.lang.syntax.ArchRuleDefinition.noMethods;

/**
 * The module rules of CLAUDE.md, checked on the compiled production classes (Task 20).
 * A violation fails the build with the offending class and line, instead of waiting for a review.
 * <p>
 * Allowed exception: {@code loadtest} (profile "loadtest" only) seeds users with preset hashes
 * through the auth module's repository; it is a test tool shipped in main, not a module.
 */
@AnalyzeClasses(packages = "com.mockwallet", importOptions = ImportOption.DoNotIncludeTests.class)
class ArchitectureTest {

    private static final String ROOT = "com.mockwallet.";
    private static final String LOADTEST = ROOT + "loadtest..";
    private static final List<String> MODULES =
            List.of("auth", "wallet", "transaction", "ledger", "webhook", "notification", "infrastructure");

    /** Module X's Spring Data repositories are used by module X only: others go through its service interface. */
    @ArchTest
    static void repositoriesAreUsedOnlyInsideTheirModule(JavaClasses classes) {
        for (String module : MODULES) {
            DescribedPredicate<JavaClass> repositoriesOfModule = JavaClass.Predicates.assignableTo(Repository.class)
                    .and(resideInAPackage(ROOT + module + ".."))
                    .as("Spring Data repositories of module '" + module + "'");
            noClasses().that().resideOutsideOfPackages(ROOT + module + "..", LOADTEST)
                    .should().dependOnClassesThat(repositoriesOfModule)
                    .because("modules talk through service interfaces (UserQueryService, WalletService, LedgerService...)")
                    .check(classes);
        }
    }

    /**
     * Guard against vacuous rules: without the loadtest exemption, the repository rule MUST report
     * LoadTestSeeder (the one known cross-module use). If it ever stops doing so, the rule is broken.
     */
    @ArchTest
    static void theRepositoryRuleReallyDetectsViolations(JavaClasses classes) {
        EvaluationResult result = noClasses().that().resideOutsideOfPackage(ROOT + "auth..")
                .should().dependOnClassesThat(JavaClass.Predicates.assignableTo(Repository.class)
                        .and(resideInAPackage(ROOT + "auth..")))
                .evaluate(classes);
        assertThat(result.hasViolation()).isTrue();
        assertThat(result.getFailureReport().getDetails()).anyMatch(line -> line.contains("LoadTestSeeder"));
    }

    /** Entities stay inside their module (cross-module references are UUIDs); shared enums are fine. */
    @ArchTest
    static void entitiesDoNotLeakAcrossModules(JavaClasses classes) {
        for (String module : MODULES) {
            DescribedPredicate<JavaClass> entitiesOfModule = resideInAPackage(ROOT + module + ".entity..")
                    .and(not(JavaClass.Predicates.ENUMS))
                    .as("entity classes (not enums) of module '" + module + "'");
            noClasses().that().resideOutsideOfPackages(ROOT + module + "..", LOADTEST)
                    .should().dependOnClassesThat(entitiesOfModule)
                    .because("cross-module references are UUIDs, never @ManyToOne or shared entities")
                    .check(classes);
        }
    }

    /** The two classes that move money; both write the ledger lines in the same transaction. */
    private static final DescribedPredicate<JavaClass> MONEY_MOVERS =
            HasName.Predicates.name(ROOT + "transaction.service.DoubleEntryBooker")
                    .or(HasName.Predicates.name(ROOT + "transaction.service.ReversalService"))
                    .<JavaClass>forSubtype()
                    .as("DoubleEntryBooker or ReversalService");

    /** Ledger lines are written by LedgerService.post only, and only by the two money-moving classes. */
    @ArchTest
    static final ArchRule ledgerIsWrittenOnlyThroughLedgerService = methods()
            .that().areDeclaredIn(LedgerService.class).and().haveName("post")
            .should().onlyBeCalled().byClassesThat(MONEY_MOVERS)
            .because("every balance change has its double-entry lines, written in the same transaction");

    /** Balances move only through WalletService.debit/credit, called by the same two classes. */
    @ArchTest
    static final ArchRule walletBalanceChangesOnlyWithLedger = methods()
            .that().areDeclaredIn(WalletService.class).and().haveNameMatching("debit|credit")
            .should().onlyBeCalled().byClassesThat(MONEY_MOVERS)
            .because("a balance change without ledger lines breaks balance = SUM(CREDIT) - SUM(DEBIT)");

    /** Wallet.debit/credit (the entity) are reached only through WalletServiceImpl, which refuses unlocked wallets. */
    @ArchTest
    static final ArchRule walletEntityMutatedOnlyByWalletService = methods()
            .that().areDeclaredIn(Wallet.class).and().haveNameMatching("debit|credit")
            .should().onlyBeCalled().byClassesThat().haveSimpleName("WalletServiceImpl")
            .because("WalletServiceImpl checks the PESSIMISTIC_WRITE lock before any balance change");

    /** Controllers never touch repositories: they call services (transactions, checks, idempotency live there). */
    @ArchTest
    static final ArchRule controllersDoNotUseRepositories = noClasses()
            .that().areAnnotatedWith(RestController.class)
            .should().dependOnClassesThat().areAssignableTo(Repository.class);

    /** Facades run BCrypt/Redis/DNS before the money transaction: they must never open one themselves. */
    @ArchTest
    static final ArchRule facadesAreNotTransactional = classes()
            .that().haveSimpleNameEndingWith("Facade")
            .should().notBeAnnotatedWith(Transactional.class);

    @ArchTest
    static final ArchRule facadeMethodsAreNotTransactional = noMethods()
            .that().areDeclaredInClassesThat().haveSimpleNameEndingWith("Facade")
            .should().beAnnotatedWith(Transactional.class)
            .because("external I/O (BCrypt, Redis, DNS) must not hold a database connection or row locks");

    /** Modules form a directed acyclic graph: no A -> B -> A, at any distance. */
    @ArchTest
    static final ArchRule modulesAreFreeOfCycles = slices().matching(ROOT + "(*)..")
            .should().beFreeOfCycles()
            .because("a cycle ties two modules together: neither can change or be extracted alone");

    /** The shared kernel sits below every module: it may not know any of them (was violated, see docs/architecture-review.md). */
    @ArchTest
    static final ArchRule infrastructureKnowsNoBusinessModule = noClasses()
            .that().resideInAPackage(ROOT + "infrastructure..")
            .should().dependOnClassesThat().resideInAnyPackage(MODULES.stream()
                    .filter(m -> !m.equals("infrastructure")).map(m -> ROOT + m + "..").toArray(String[]::new))
            .because("dependencies point down to the shared kernel, never up from it");

    /** A module's DTOs (request/response shapes) are its own: other modules use its service API. */
    @ArchTest
    static final ArchRule dtosAreNotSharedAcrossModules = noClasses()
            .that().resideInAPackage(ROOT + "transaction..")
            .should().dependOnClassesThat().resideInAnyPackage(ROOT + "auth.dto..", ROOT + "webhook.dto..", ROOT + "ledger.dto..")
            .because("shared constants and rules live in infrastructure.common (e.g. PhoneNumbers.REGEX)");
}
