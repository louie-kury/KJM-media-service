package com.louiekury.media;

import static org.junit.jupiter.api.Assertions.assertTrue;
import static com.tngtech.archunit.lang.syntax.ArchRuleDefinition.noClasses;
import static com.tngtech.archunit.library.dependencies.SlicesRuleDefinition.slices;

import com.tngtech.archunit.core.domain.JavaClass;
import com.tngtech.archunit.core.domain.JavaClasses;
import com.tngtech.archunit.core.importer.ClassFileImporter;
import com.tngtech.archunit.core.importer.ImportOption;
import com.tngtech.archunit.lang.ArchRule;
import java.util.List;
import java.util.Set;
import org.junit.jupiter.api.Test;

class ArchitectureConventionTest {
    private static final Set<String> BUSINESS_MODULES = Set.of("upload", "storage", "validation");
    private final JavaClasses classes = new ClassFileImporter()
            .withImportOption(ImportOption.Predefined.DO_NOT_INCLUDE_TESTS)
            .importPackages("com.louiekury.media");

    @Test
    void productionClassesMustNotUseRecords() {
        List<String> violations = recordViolations(classes);
        assertTrue(violations.isEmpty(), "record 금지 위반: " + violations);
    }

    private static List<String> recordViolations(JavaClasses candidates) {
        return candidates.stream()
                .filter(type -> type.reflect().isRecord())
                .map(JavaClass::getName)
                .toList();
    }

    @Test
    void outputPortsMustBeNamedAsPorts() {
        List<String> violations = portNameViolations(classes);
        assertTrue(violations.isEmpty(), "출력 포트 이름 위반: " + violations);
    }

    private static List<String> portNameViolations(JavaClasses candidates) {
        return candidates.stream()
                .filter(type -> type.getPackageName().contains(".application.port.out"))
                .filter(JavaClass::isInterface)
                .filter(type -> !type.getName().contains("$"))
                .filter(type -> !type.getSimpleName().endsWith("Port"))
                .map(JavaClass::getName)
                .toList();
    }

    @Test
    void applicationMustNotDependOnAnotherModuleServiceImplementation() {
        List<String> violations = crossModuleServiceViolations(classes);
        assertTrue(violations.isEmpty(), "다른 모듈 서비스 구현체 의존: " + violations);
    }

    private static List<String> crossModuleServiceViolations(JavaClasses candidates) {
        return candidates.stream()
                .filter(type -> type.getPackageName().contains(".application"))
                .flatMap(type -> type.getDirectDependenciesFromSelf().stream())
                .filter(dependency -> dependency.getTargetClass().getSimpleName().endsWith("Service"))
                .filter(dependency -> dependency.getTargetClass().getPackageName().contains(".application"))
                .filter(dependency -> !module(dependency.getOriginClass()).equals(module(dependency.getTargetClass())))
                .map(Object::toString)
                .sorted()
                .toList();
    }

    @Test
    void businessModulesMustNotDependOnOtherModulesInternals() {
        List<String> violations = crossModuleInternalViolations(classes);
        assertTrue(violations.isEmpty(), "다른 모듈 내부 구현 의존: " + violations);
    }

    private static List<String> crossModuleInternalViolations(JavaClasses candidates) {
        return candidates.stream()
                .filter(type -> BUSINESS_MODULES.contains(module(type)))
                .flatMap(type -> type.getDirectDependenciesFromSelf().stream())
                .filter(dependency -> BUSINESS_MODULES.contains(module(dependency.getTargetClass())))
                .filter(dependency -> !module(dependency.getOriginClass()).equals(module(dependency.getTargetClass())))
                .filter(dependency -> {
                    JavaClass target = dependency.getTargetClass();
                    String targetPackage = target.getPackageName();
                    return targetPackage.contains(".domain") || targetPackage.contains(".adapter")
                            || (targetPackage.contains(".application") && target.getSimpleName().endsWith("Service"));
                })
                .map(Object::toString)
                .sorted()
                .toList();
    }

    @Test
    void detectsOneWayInternalDependenciesButAllowsPublicContracts() {
        JavaClasses violations = new ClassFileImporter().importClasses(
                com.louiekury.media.upload.fixture.InvalidDomainDependency.class,
                com.louiekury.media.upload.fixture.InvalidAdapterDependency.class,
                com.louiekury.media.upload.fixture.InvalidServiceDependency.class,
                com.louiekury.media.storage.domain.fixture.InternalDomain.class,
                com.louiekury.media.storage.adapter.fixture.InternalAdapter.class,
                com.louiekury.media.storage.application.fixture.InternalService.class);
        List<String> detected = crossModuleInternalViolations(violations);
        assertTrue(detected.stream().anyMatch(value -> value.contains("InvalidDomainDependency")));
        assertTrue(detected.stream().anyMatch(value -> value.contains("InvalidAdapterDependency")));
        assertTrue(detected.stream().anyMatch(value -> value.contains("InvalidServiceDependency")));

        JavaClasses allowed = new ClassFileImporter().importClasses(
                com.louiekury.media.upload.fixture.PublicContractDependency.class,
                com.louiekury.media.storage.application.fixture.PublicUseCase.class,
                com.louiekury.media.storage.application.fixture.PublicResult.class,
                com.louiekury.media.shared.MediaUsage.class);
        assertTrue(crossModuleInternalViolations(allowed).isEmpty());
    }

    @Test
    void domainMustNotDependOnApplicationAdaptersOrFrameworks() {
        domainRule().check(classes);
    }

    @Test
    void applicationMustNotDependOnAdaptersOrExternalSdk() {
        applicationRule().check(classes);
    }

    @Test
    void mediaModulesMustNotHaveDependencyCycles() {
        moduleCycleRule().check(classes);
    }

    @Test
    void rulesDetectDeliberateLayerAndCycleViolations() {
        JavaClasses examples = new ClassFileImporter().importPackages(
                "com.louiekury.media.fixtureone", "com.louiekury.media.fixturetwo");
        assertTrue(domainRule().evaluate(examples).hasViolation());
        assertTrue(applicationRule().evaluate(examples).hasViolation());
        assertTrue(moduleCycleRule().evaluate(examples).hasViolation());
        assertTrue(!recordViolations(examples).isEmpty());
        assertTrue(!portNameViolations(examples).isEmpty());
        assertTrue(!crossModuleServiceViolations(examples).isEmpty());
    }

    private static ArchRule domainRule() {
        return noClasses().that().resideInAPackage("..domain..")
                .should().dependOnClassesThat().resideInAnyPackage(
                        "..application..", "..adapter..", "org.springframework..", "jakarta.persistence..",
                        "software.amazon.awssdk..");
    }

    private static ArchRule applicationRule() {
        return noClasses().that().resideInAPackage("..application..")
                .should().dependOnClassesThat().resideInAnyPackage("..adapter..", "software.amazon.awssdk..");
    }

    private static ArchRule moduleCycleRule() {
        return slices().matching("com.louiekury.media.(*)..")
                .should().beFreeOfCycles();
    }

    private static String module(JavaClass type) {
        String name = type.getPackageName();
        String prefix = "com.louiekury.media.";
        if (!name.startsWith(prefix)) return "";
        return name.substring(prefix.length()).split("\\.")[0];
    }
}
