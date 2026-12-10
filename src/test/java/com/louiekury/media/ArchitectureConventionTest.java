package com.louiekury.media;
import com.louiekury.media.config.fixture.RootConfiguration;
import com.louiekury.media.domain.exception.BusinessException;
import com.louiekury.media.domain.exception.fixture.InvalidBusinessError;
import com.louiekury.media.fixtureone.adapter.in.InboundDependencyExamples;
import com.louiekury.media.fixtureone.adapter.out.AllowedHttpAdapter;
import com.louiekury.media.fixtureone.application.ArchitectureExamples;
import com.louiekury.media.fixtureone.application.GenericContractExamples;
import com.louiekury.media.fixtureone.application.InvalidNewModuleDependency;
import com.louiekury.media.fixtureone.application.port.in.query.CatalogQuery;
import com.louiekury.media.fixtureone.application.port.in.query.FixtureQuery;
import com.louiekury.media.fixtureone.config.ModuleConfiguration;
import com.louiekury.media.fixtureone.domain.DomainTechnicalDependencies;
import com.louiekury.media.global.config.MediaConfiguration;
import com.louiekury.media.storage.adapter.fixture.InternalAdapter;
import com.louiekury.media.storage.application.createmediastorage.CreateMediaStorageUseCase;
import com.louiekury.media.storage.application.fixture.InternalHelper;
import com.louiekury.media.storage.application.fixture.InternalService;
import com.louiekury.media.storage.application.fixture.PublicResult;
import com.louiekury.media.storage.application.fixture.PublicUseCase;
import com.louiekury.media.storage.application.port.out.GetMediaObjectMetadataPort;
import com.louiekury.media.storage.domain.fixture.InternalDomain;
import com.louiekury.media.upload.application.service.command.CreatePreparedUploadService;
import com.louiekury.media.upload.domain.UploadJob;
import com.louiekury.media.upload.fixture.GenericContractConsumers;
import com.louiekury.media.upload.fixture.InvalidAdapterDependency;
import com.louiekury.media.upload.fixture.InvalidDomainDependency;
import com.louiekury.media.upload.fixture.InvalidServiceDependency;
import com.louiekury.media.upload.fixture.InvalidStaticHelperDependency;
import com.louiekury.media.upload.fixture.PublicContractDependency;
import com.louiekury.media.validation.application.createmediavalidation.CreateMediaValidationUseCase;
import com.tngtech.archunit.core.domain.Dependency;
import com.tngtech.archunit.core.domain.JavaClass;
import com.tngtech.archunit.core.domain.JavaClasses;
import com.tngtech.archunit.core.domain.JavaModifier;
import com.tngtech.archunit.core.importer.ClassFileImporter;
import com.tngtech.archunit.core.importer.ImportOption;
import com.tngtech.archunit.lang.ArchRule;
import java.lang.reflect.GenericArrayType;
import java.lang.reflect.ParameterizedType;
import java.lang.reflect.Type;
import java.lang.reflect.TypeVariable;
import java.lang.reflect.WildcardType;
import java.net.URI;
import java.net.http.HttpClient;
import java.util.Arrays;
import java.util.HashSet;
import java.util.List;
import java.util.Set;
import java.util.stream.Collectors;
import java.util.stream.Stream;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.core.ResolvableType;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Isolation;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;

import static com.tngtech.archunit.lang.syntax.ArchRuleDefinition.classes;
import static com.tngtech.archunit.lang.syntax.ArchRuleDefinition.noClasses;
import static com.tngtech.archunit.library.dependencies.SlicesRuleDefinition.slices;
import static org.junit.jupiter.api.Assertions.assertAll;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

class ArchitectureConventionTest {
    private static final String ROOT = "com.louiekury.media";
    private static final Set<String> COMMON_PACKAGES = Set.of("global", "config", "shared", "domain");
    private static final Set<String> BUSINESS_LAYERS = Set.of("application", "domain", "adapter");
    private static final List<String> TECHNOLOGY_PACKAGES = List
        .of(
            "org.springframework",
            "jakarta.persistence",
            "jakarta.transaction",
            "org.hibernate",
            "java.sql",
            "javax.sql",
            "software.amazon.awssdk",
            "com.fasterxml.jackson",
            "tools.jackson",
            "java.net.http"
        );
    private static final JavaClasses CLASSES = new ClassFileImporter()
        .withImportOption(ImportOption.Predefined.DO_NOT_INCLUDE_TESTS)
        .importPackages(ROOT);

    @Test
    @DisplayName("운영 검사에는 각 업무 모듈과 공통 타입이 포함되고 예제는 제외된다")
    void importsProductionModulesAndCommonTypesWithoutFixtures() {
        for (Class<?> representative : List
            .of(
                UploadJob.class,
                CreateMediaStorageUseCase.class,
                CreateMediaValidationUseCase.class,
                BusinessException.class,
                MediaConfiguration.class
            )) {
            assertTrue(CLASSES.contain(representative), representative.getName());
        }
        assertFalse(CLASSES.contain(InvalidNewModuleDependency.class));
        assertFalse(CLASSES.contain(InvalidDomainDependency.class));
        assertFalse(CLASSES.contain(InvalidBusinessError.class));
    }

    @Test
    @DisplayName("프로덕션 클래스를 검사하면 record 선언이 없다")
    void productionClassesMustNotUseRecords() {
        List<String> violations = recordViolations(CLASSES);
        assertTrue(violations.isEmpty(), "record 금지 위반: " + violations);
    }

    private static List<String> recordViolations(JavaClasses candidates) {
        return candidates.stream().filter(type -> type.reflect().isRecord()).map(JavaClass::getName).toList();
    }

    @Test
    @DisplayName("출력 포트 인터페이스의 이름은 Port로 끝난다")
    void outputPortsMustBeNamedAsPorts() {
        List<String> violations = portNameViolations(CLASSES);
        assertTrue(violations.isEmpty(), "출력 포트 이름 위반: " + violations);
    }

    @Test
    @DisplayName("업로드 입력 포트와 서비스는 변경과 조회 패키지에 위치한다")
    void uploadUseCasesAndServicesMustUseCommandOrQueryPackages() {
        String application = ROOT + ".upload.application";
        classes()
            .that()
            .resideInAPackage(application + "..")
            .and()
            .haveSimpleNameEndingWith("UseCase")
            .should()
            .resideInAnyPackage(application + ".port.in.command", application + ".port.in.query")
            .check(CLASSES);
        classes()
            .that()
            .resideInAPackage(application + "..")
            .and()
            .haveSimpleNameEndingWith("Service")
            .should()
            .resideInAnyPackage(application + ".service.command", application + ".service.query")
            .check(CLASSES);
    }

    @Test
    @DisplayName("업로드 영속성 구현은 MySQL 패키지에 위치한다")
    void uploadPersistenceMustUseMySqlPackages() {
        String adapters = ROOT + ".upload.adapter.out";
        noClasses().should().resideInAPackage(adapters + ".persistence..").check(CLASSES);
        classes()
            .that()
            .resideInAPackage(adapters + "..")
            .and()
            .areAnnotatedWith(jakarta.persistence.Entity.class)
            .should()
            .resideInAPackage(adapters + ".mysql.entity")
            .check(CLASSES);
    }

    private static List<String> portNameViolations(JavaClasses candidates) {
        return candidates
            .stream()
            .filter(type -> type.getPackageName().contains(".application.port.out"))
            .filter(JavaClass::isInterface)
            .filter(type -> !type.getName().contains("$"))
            .filter(type -> !type.getSimpleName().endsWith("Port"))
            .map(JavaClass::getName)
            .toList();
    }

    @Test
    @DisplayName("같은 모듈의 서비스와 입력 어댑터는 서비스 구현체를 직접 주입하지 않는다")
    void inboundCodeMustInjectUseCasesInsteadOfImplementations() {
        assertNoViolations(serviceInjectionViolations(CLASSES));
    }

    @Test
    @DisplayName("업무 모듈은 다른 모듈의 공개 입력 계약을 사용한다")
    void businessModulesMustNotDependOnOtherModulesInternals() {
        assertNoViolations(crossModuleInternalViolations(CLASSES));
    }

    @Test
    @DisplayName("다른 모듈의 내부 구현 참조는 탐지하고 공개 계약 참조는 허용한다")
    void detectsOneWayInternalDependenciesButAllowsPublicContracts() {
        JavaClasses examples = new ClassFileImporter()
            .importClasses(
                UploadJob.class,
                InvalidDomainDependency.class,
                InvalidAdapterDependency.class,
                InvalidServiceDependency.class,
                InternalDomain.class,
                InternalAdapter.class,
                InternalService.class,
                ArchitectureExamples.InternalDependencies.class,
                InternalHelper.class,
                GetMediaObjectMetadataPort.class,
                InvalidStaticHelperDependency.class,
                FixtureQuery.class,
                FixtureQuery.HelperResult.class
            );
        List<Dependency> detected = crossModuleInternalViolations(examples);
        assertDependency(detected, InvalidDomainDependency.class, InternalDomain.class);
        assertDependency(detected, InvalidAdapterDependency.class, InternalAdapter.class);
        assertDependency(detected, InvalidServiceDependency.class, InternalService.class);
        assertDependency(detected, ArchitectureExamples.InternalDependencies.class, InternalHelper.class);
        assertDependency(detected, ArchitectureExamples.InternalDependencies.class, GetMediaObjectMetadataPort.class);
        assertDependency(detected, InvalidStaticHelperDependency.class, FixtureQuery.HelperResult.class);

        JavaClasses allowed = new ClassFileImporter()
            .importClasses(
                UploadJob.class,
                PublicContractDependency.class,
                PublicUseCase.class,
                PublicResult.class,
                FixtureQuery.class,
                FixtureQuery.Result.class
            );
        assertNoViolations(crossModuleInternalViolations(allowed));
    }

    @Test
    @DisplayName("새 업무 모듈도 다른 모듈의 내부 타입을 참조하면 탐지한다")
    void detectsCrossModuleDependenciesFromNewBusinessModule() {
        JavaClasses examples = new ClassFileImporter()
            .importClasses(InvalidNewModuleDependency.class, InternalDomain.class);
        assertDependency(
            crossModuleInternalViolations(examples),
            InvalidNewModuleDependency.class,
            InternalDomain.class
        );
    }

    @Test
    @DisplayName("도메인과 공통 예외는 애플리케이션, 어댑터, 설정 및 외부 기술에 의존하지 않는다")
    void domainMustNotDependOnApplicationAdaptersOrFrameworks() {
        domainRule().check(CLASSES);
    }

    @Test
    @DisplayName("애플리케이션은 서비스 어노테이션 외의 외부 기술과 어댑터 및 설정에 의존하지 않는다")
    void applicationMustNotDependOnAdaptersOrExternalSdk() {
        assertNoViolations(applicationViolations(CLASSES));
    }

    @Test
    @DisplayName("미디어 모듈 사이에는 순환 의존이 없다")
    void mediaModulesMustNotHaveDependencyCycles() {
        moduleCycleRule().check(CLASSES);
    }

    @Test
    @DisplayName("같은 업무 모듈의 서비스 구현체 주입을 탐지하고 공개 입력 포트 주입은 허용한다")
    void detectsSameModuleServiceInjection() {
        var examples = new ClassFileImporter()
            .importClasses(
                ArchitectureExamples.SameModuleService.class,
                ArchitectureExamples.AllowedService.class,
                CreatePreparedUploadService.class,
                InboundDependencyExamples.InvalidInboundAdapter.class,
                InboundDependencyExamples.ValidInboundAdapter.class,
                FixtureQuery.class
            );
        var violations = serviceInjectionViolations(examples);
        assertDependency(
            violations,
            ArchitectureExamples.SameModuleService.class,
            ArchitectureExamples.AllowedService.class
        );
        assertDependency(
            violations,
            InboundDependencyExamples.InvalidInboundAdapter.class,
            ArchitectureExamples.AllowedService.class
        );
        assertFalse(violations.stream().anyMatch(dependency -> {
            var origin = dependency.getOriginClass();
            return origin.isEquivalentTo(InboundDependencyExamples.ValidInboundAdapter.class)
                || origin.isEquivalentTo(CreatePreparedUploadService.class);
        }), violations.toString());
    }

    @Test
    @DisplayName("서비스 구현체 배열 주입을 탐지하고 입력 포트 배열은 허용한다")
    void detectsServiceImplementationArrays() {
        var examples = new ClassFileImporter()
            .importClasses(
                InboundDependencyExamples.InvalidArrayFieldAdapter.class,
                InboundDependencyExamples.InvalidArrayConstructorAdapter.class,
                InboundDependencyExamples.InvalidGenericArrayAdapter.class,
                InboundDependencyExamples.ValidPortArrayAdapter.class,
                ArchitectureExamples.AllowedService.class,
                FixtureQuery.class
            );
        var violations = serviceInjectionViolations(examples);
        assertAll(
            () -> assertDependency(
                violations,
                InboundDependencyExamples.InvalidArrayFieldAdapter.class,
                ArchitectureExamples.AllowedService.class
            ),
            () -> assertDependency(
                violations,
                InboundDependencyExamples.InvalidArrayConstructorAdapter.class,
                ArchitectureExamples.AllowedService.class
            ),
            () -> assertDependency(
                violations,
                InboundDependencyExamples.InvalidGenericArrayAdapter.class,
                ArchitectureExamples.AllowedService.class
            ),
            () -> assertFalse(
                violations
                    .stream()
                    .anyMatch(
                        dependency -> dependency
                            .getOriginClass()
                            .isEquivalentTo(InboundDependencyExamples.ValidPortArrayAdapter.class)
                    ),
                violations::toString
            )
        );
    }

    @Test
    @DisplayName("공개 포트가 상속한 제네릭 메서드의 입력과 결과만 다른 모듈에 공개한다")
    void resolvesInheritedGenericInputContracts() {
        var examples = new ClassFileImporter()
            .importClasses(
                UploadJob.class,
                CatalogQuery.class,
                GenericContractExamples.Lookup.class,
                GenericContractExamples.RelayedLookup.class,
                GenericContractExamples.Request.class,
                GenericContractExamples.View.class,
                GenericContractExamples.Unused.class,
                GenericContractConsumers.PublicContractConsumer.class,
                GenericContractConsumers.InvalidConsumer.class
            );
        var violations = crossModuleInternalViolations(examples);
        assertDependency(
            violations,
            GenericContractConsumers.InvalidConsumer.class,
            GenericContractExamples.Unused.class
        );
        assertFalse(
            violations
                .stream()
                .anyMatch(
                    dependency -> dependency
                        .getOriginClass()
                        .isEquivalentTo(GenericContractConsumers.PublicContractConsumer.class)
                ),
            violations::toString
        );
    }

    @Test
    @DisplayName("공개 포트 제네릭 메서드의 모든 교차 상한을 다른 모듈에 공개한다")
    void exposesAllIntersectionBoundsOfPublicPort() {
        var examples = new ClassFileImporter()
            .importClasses(
                UploadJob.class,
                CatalogQuery.class,
                GenericContractExamples.BoundedLookup.class,
                GenericContractExamples.PrimaryBound.class,
                GenericContractExamples.SecondaryBound.class,
                GenericContractConsumers.IntersectionBoundConsumer.class
            );
        var violations = crossModuleInternalViolations(examples);
        assertNoViolations(violations);
    }

    @Test
    @DisplayName("상속한 공개 포트의 매개변수화된 교차 상한은 선언 순서와 관계없이 공개한다")
    void resolvesParameterizedIntersectionBoundsInEitherOrder() {
        var examples = new ClassFileImporter()
            .importClasses(
                UploadJob.class,
                CatalogQuery.class,
                CatalogQuery.KeyQuery.class,
                CatalogQuery.ReversedKeyQuery.class,
                GenericContractExamples.KeyLookup.class,
                GenericContractExamples.ReversedKeyLookup.class,
                GenericContractExamples.Named.class,
                GenericContractExamples.Keyed.class,
                GenericContractExamples.MediaKey.class,
                GenericContractExamples.ReversedMediaKey.class,
                GenericContractConsumers.ParameterizedBoundConsumer.class,
                GenericContractConsumers.ReversedBoundConsumer.class
            );
        assertNoViolations(crossModuleInternalViolations(examples));
    }

    @Test
    @DisplayName("상속한 공개 포트의 와일드카드 입력에 포함된 교차 상한의 타입 인자를 공개한다")
    void resolvesParameterizedBoundsInWildcardParameters() {
        var examples = new ClassFileImporter()
            .importClasses(
                UploadJob.class,
                CatalogQuery.class,
                CatalogQuery.KeyInputQuery.class,
                GenericContractExamples.KeyInput.class,
                GenericContractExamples.Named.class,
                GenericContractExamples.Keyed.class,
                GenericContractExamples.InputMediaKey.class,
                GenericContractConsumers.WildcardParameterConsumer.class
            );
        assertNoViolations(crossModuleInternalViolations(examples));
    }

    @Test
    @DisplayName("이름이 같은 메서드 타입 변수는 상속 포트의 미사용 타입 인자를 공개하지 않는다")
    void keepsShadowedTypeArgumentsInternal() {
        var examples = new ClassFileImporter()
            .importClasses(
                UploadJob.class,
                CatalogQuery.class,
                CatalogQuery.ShadowedQuery.class,
                GenericContractExamples.ShadowedLookup.class,
                GenericContractExamples.Named.class,
                GenericContractExamples.Keyed.class,
                GenericContractExamples.UnusedBoundArgument.class,
                GenericContractConsumers.ShadowedPublicConsumer.class,
                GenericContractConsumers.ShadowedTypeConsumer.class
            );
        var violations = crossModuleInternalViolations(examples);
        assertDependency(
            violations,
            GenericContractConsumers.ShadowedTypeConsumer.class,
            GenericContractExamples.UnusedBoundArgument.class
        );
        assertFalse(
            violations
                .stream()
                .anyMatch(
                    dependency -> dependency
                        .getOriginClass()
                        .isEquivalentTo(GenericContractConsumers.ShadowedPublicConsumer.class)
                ),
            violations::toString
        );
    }

    @Test
    @DisplayName("JDK HTTP 기술 의존은 도메인·애플리케이션에서 탐지하고 출력 어댑터에서는 허용한다")
    void restrictsJdkHttpClientToOutboundAdapter() {
        var examples = new ClassFileImporter()
            .importClasses(
                DomainTechnicalDependencies.class,
                ArchitectureExamples.TechnicalDependencyService.class,
                AllowedHttpAdapter.class
            );
        var domainViolations = domainRule().evaluate(examples).getFailureReport().getDetails();
        var applicationViolations = applicationViolations(examples);
        assertAll(
            () -> assertReported(domainViolations, DomainTechnicalDependencies.class, HttpClient.class),
            () -> assertDependency(
                applicationViolations,
                ArchitectureExamples.TechnicalDependencyService.class,
                HttpClient.class
            ),
            () -> assertFalse(
                domainViolations
                    .stream()
                    .anyMatch(
                        detail -> detail.contains(URI.class.getName())
                            || detail.contains(AllowedHttpAdapter.class.getName())
                    ),
                domainViolations::toString
            ),
            () -> assertFalse(
                applicationViolations
                    .stream()
                    .anyMatch(dependency -> dependency.getOriginClass().isEquivalentTo(AllowedHttpAdapter.class)),
                applicationViolations::toString
            )
        );
    }

    @Test
    @DisplayName("서비스 어노테이션을 허용하고 같은 서비스의 기술 타입 사용은 탐지한다")
    void verifiesServiceAnnotationAllowance() {
        var examples = new ClassFileImporter()
            .importClasses(
                ArchitectureExamples.AllowedService.class,
                ArchitectureExamples.TechnicalDependencyService.class
            );
        var violations = applicationViolations(examples);
        for (Class<?> type : List
            .of(
                MediaConfiguration.class,
                RootConfiguration.class,
                ModuleConfiguration.class,
                org.springframework.data.domain.Pageable.class,
                jakarta.persistence.EntityManager.class,
                org.hibernate.Session.class,
                java.sql.Connection.class,
                software.amazon.awssdk.services.s3.S3Client.class,
                org.springframework.web.client.RestClient.class,
                org.springframework.context.ApplicationContext.class,
                Propagation.class
            )) {
            assertDependency(violations, ArchitectureExamples.TechnicalDependencyService.class, type);
        }
        assertFalse(
            violations
                .stream()
                .anyMatch(
                    dependency -> dependency.getOriginClass().isEquivalentTo(ArchitectureExamples.AllowedService.class)
                ),
            violations.toString()
        );
        assertFalse(
            violations
                .stream()
                .anyMatch(dependency -> dependency.getDescription().contains(" has annotation member of type ")),
            violations.toString()
        );
    }

    @Test
    @DisplayName("도메인과 공통 예외는 설정과 외부 기술 의존을 각각 탐지한다")
    void detectsDomainTechnologyAndConfigurationDependencies() {
        var examples = new ClassFileImporter()
            .importClasses(DomainTechnicalDependencies.class, InvalidBusinessError.class, BusinessException.class);
        var details = domainRule().evaluate(examples).getFailureReport().getDetails();
        for (Class<?> type : List
            .of(
                MediaConfiguration.class,
                RootConfiguration.class,
                ModuleConfiguration.class,
                org.springframework.context.ApplicationContext.class,
                jakarta.persistence.EntityManager.class,
                org.hibernate.Session.class,
                software.amazon.awssdk.services.s3.S3Client.class,
                com.fasterxml.jackson.annotation.JsonIgnore.class
            )) {
            assertReported(details, DomainTechnicalDependencies.class, type);
        }
        assertReported(details, InvalidBusinessError.class, org.hibernate.Session.class);
        assertFalse(
            details.stream().anyMatch(detail -> detail.contains(BusinessException.class.getName())),
            details.toString()
        );
    }

    @Test
    @DisplayName("규칙을 위반하는 예제에서 계층과 순환 의존 및 타입 규칙 위반을 모두 탐지한다")
    void rulesDetectDeliberateLayerAndCycleViolations() {
        JavaClasses examples = new ClassFileImporter()
            .importPackages("com.louiekury.media.fixtureone", "com.louiekury.media.fixturetwo");
        assertReported(
            domainRule().evaluate(examples).getFailureReport().getDetails(),
            com.louiekury.media.fixtureone.domain.InvalidDomain.class,
            com.louiekury.media.fixturetwo.application.InvalidApplication.class
        );
        assertDependency(
            applicationViolations(examples),
            com.louiekury.media.fixturetwo.application.InvalidApplication.class,
            com.louiekury.media.fixturetwo.adapter.InvalidAdapter.class
        );
        assertTrue(moduleCycleRule().evaluate(examples).hasViolation());
        assertTrue(!recordViolations(examples).isEmpty());
        assertTrue(!portNameViolations(examples).isEmpty());
    }

    private static ArchRule domainRule() {
        String[] forbidden = Stream
            .concat(
                Stream
                    .of(
                        ROOT + ".global..",
                        ROOT + ".config..",
                        ROOT + ".*.application..",
                        ROOT + ".*.adapter..",
                        ROOT + ".*.config.."
                    ),
                TECHNOLOGY_PACKAGES.stream().map(name -> name + "..")
            )
            .toArray(String[]::new);
        return noClasses()
            .that()
            .resideInAnyPackage(ROOT + ".domain..", ROOT + ".*.domain..")
            .should()
            .dependOnClassesThat()
            .resideInAnyPackage(forbidden);
    }

    private static List<Dependency> crossModuleInternalViolations(JavaClasses candidates) {
        Set<String> modules = candidates
            .stream()
            .filter(type -> BUSINESS_LAYERS.contains(layer(type)))
            .map(ArchitectureConventionTest::module)
            .filter(name -> !COMMON_PACKAGES.contains(name))
            .collect(Collectors.toSet());
        Set<JavaClass> contracts = publicContracts(candidates);
        return candidates
            .stream()
            .filter(type -> modules.contains(module(type)))
            .flatMap(type -> type.getDirectDependenciesFromSelf().stream())
            .filter(dependency -> modules.contains(module(dependency.getTargetClass())))
            .filter(dependency -> !module(dependency.getOriginClass()).equals(module(dependency.getTargetClass())))
            .filter(dependency -> !contracts.contains(dependency.getTargetClass()))
            .sorted()
            .toList();
    }

    private static Set<JavaClass> publicContracts(JavaClasses candidates) {
        return candidates
            .stream()
            .filter(ArchitectureConventionTest::isPublicInputPort)
            .flatMap(
                port -> Stream
                    .concat(
                        Stream.of(port),
                        publicSignatureTypeNames(port)
                            .distinct()
                            .filter(candidates::contain)
                            .map(candidates::get)
                            .filter(type -> module(type).equals(module(port)))
                            .filter(
                                type -> "application".equals(layer(type))
                                    && !inside(type, module(type) + ".application.port.out")
                                    && type.getModifiers().contains(JavaModifier.PUBLIC)
                                    && !isServiceImplementation(type)
                            )
                    )
            )
            .collect(Collectors.toSet());
    }

    private static Stream<String> publicSignatureTypeNames(JavaClass port) {
        Class<?> context = port.reflect();
        return port
            .getAllMethods()
            .stream()
            .filter(
                method -> method.getModifiers().contains(JavaModifier.PUBLIC)
                    && !method.getModifiers().contains(JavaModifier.STATIC)
            )
            .flatMap(method -> {
                var declared = Stream
                    .concat(Stream.of(method.getReturnType()), method.getParameterTypes().stream())
                    .flatMap(type -> type.getAllInvolvedRawTypes().stream())
                    .map(JavaClass::getName);
                var reflected = method.reflect();
                var resolved = Stream
                    .concat(
                        Stream.of(reflected.getGenericReturnType()),
                        Arrays.stream(reflected.getGenericParameterTypes())
                    )
                    .flatMap(type -> resolvedTypes(type, context, new HashSet<>()))
                    .map(Class::getName);
                return Stream.concat(declared, resolved);
            });
    }

    private static Stream<Class<?>> resolvedTypes(Type type, Class<?> port, Set<Type> visited) {
        if (!visited.add(type)) {
            return Stream.empty();
        }
        if (type instanceof Class<?> raw) {
            return raw.isArray() ? resolvedTypes(raw.getComponentType(), port, visited) : Stream.of(raw);
        }
        return signatureTypeParts(type, port).flatMap(part -> resolvedTypes(part, port, visited));
    }

    private static Stream<Type> signatureTypeParts(Type type, Class<?> port) {
        if (type instanceof ParameterizedType parameterized) {
            return Stream
                .concat(Stream.of(parameterized.getRawType()), Arrays.stream(parameterized.getActualTypeArguments()));
        }
        if (type instanceof TypeVariable<?> variable) {
            return Stream
                .concat(Stream.ofNullable(inheritedTypeArgument(variable, port)), Arrays.stream(variable.getBounds()));
        }
        if (type instanceof WildcardType wildcard) {
            return Stream.concat(Arrays.stream(wildcard.getUpperBounds()), Arrays.stream(wildcard.getLowerBounds()));
        }
        if (type instanceof GenericArrayType array) {
            return Stream.of(array.getGenericComponentType());
        }
        return Stream.empty();
    }

    private static Type inheritedTypeArgument(TypeVariable<?> variable, Class<?> port) {
        // A method variable can shadow a class variable with the same name.
        if (!(variable.getGenericDeclaration() instanceof Class<?> declaration)) {
            return null;
        }
        int index = Arrays.asList(declaration.getTypeParameters()).indexOf(variable);
        var actual = ResolvableType.forClass(port).as(declaration).getGeneric(index);
        return actual == ResolvableType.NONE ? null : actual.getType();
    }

    private static boolean isPublicInputPort(JavaClass type) {
        String application = module(type) + ".application";
        if (!type.isInterface() || !type.getModifiers().contains(JavaModifier.PUBLIC)
            || !"application".equals(layer(type))) {
            return false;
        }
        return (inside(type, application + ".port.in") && !inside(type, application + ".port.in.dto"))
            || (type.getSimpleName().endsWith("UseCase") && !inside(type, application + ".port"));
    }

    private static boolean isServiceImplementation(JavaClass type) {
        return !type.isInterface() && "application".equals(layer(type)) && (type.getSimpleName().endsWith("Service")
            || type.getAllRawInterfaces().stream().anyMatch(ArchitectureConventionTest::isPublicInputPort));
    }

    private static List<Dependency> serviceInjectionViolations(JavaClasses candidates) {
        return candidates
            .stream()
            .filter(type -> isServiceImplementation(type) || inside(type, module(type) + ".adapter.in"))
            .flatMap(type -> {
                Set<JavaClass> injected = Stream
                    .concat(
                        type.getFields().stream().map(field -> field.getType()),
                        type.getConstructors().stream().flatMap(constructor -> constructor.getParameterTypes().stream())
                    )
                    .flatMap(typeReference -> typeReference.getAllInvolvedRawTypes().stream())
                    .map(JavaClass::getBaseComponentType)
                    .filter(target -> !type.equals(target) && module(type).equals(module(target)))
                    .filter(ArchitectureConventionTest::isServiceImplementation)
                    .collect(Collectors.toSet());
                return type
                    .getDirectDependenciesFromSelf()
                    .stream()
                    .filter(dependency -> injected.contains(dependency.getTargetClass()))
                    .filter(dependency -> {
                        String description = dependency.getDescription();
                        return (description.startsWith("Field ")
                            && (description.contains(" has type ") || description.contains(" has generic type ")
                                || description.contains(" depends on component type ")))
                            || (description.startsWith("Constructor ")
                                && (description.contains(" has parameter of type ")
                                    || description.contains(" has generic parameter type ")
                                    || description.contains(" depends on component type ")));
                    });
            })
            .sorted()
            .toList();
    }

    private static List<Dependency> applicationViolations(JavaClasses candidates) {
        return candidates
            .stream()
            .filter(type -> "application".equals(layer(type)))
            .flatMap(type -> type.getDirectDependenciesFromSelf().stream())
            .filter(dependency -> {
                var target = dependency.getTargetClass();
                String targetLayer = layer(target);
                return "adapter".equals(targetLayer) || "config".equals(targetLayer) || inside(target, "global")
                    || inside(target, "config")
                    || TECHNOLOGY_PACKAGES.stream().anyMatch(prefix -> inPackage(target.getPackageName(), prefix));
            })
            .filter(dependency -> !isAllowedServiceAnnotation(dependency))
            .sorted()
            .toList();
    }

    private static boolean isAllowedServiceAnnotation(Dependency dependency) {
        JavaClass origin = dependency.getOriginClass();
        JavaClass target = dependency.getTargetClass();
        if (!isServiceImplementation(origin)) {
            return false;
        }
        String description = dependency.getDescription();
        if (target.isEquivalentTo(Service.class) || target.isEquivalentTo(Transactional.class)) {
            return description.contains(" is annotated with ");
        }
        if ((target.isEquivalentTo(Propagation.class) || target.isEquivalentTo(Isolation.class))
            && description.contains(" has annotation member of type ")) {
            return (origin.isAnnotatedWith(Transactional.class)
                && description.startsWith("Class <" + origin.getName() + "> has annotation member of type "))
                || origin
                    .getMethods()
                    .stream()
                    .filter(method -> method.isAnnotatedWith(Transactional.class))
                    .anyMatch(
                        method -> description.startsWith(method.getDescription() + " has annotation member of type ")
                    );
        }
        return false;
    }

    private static void assertNoViolations(List<Dependency> violations) {
        assertTrue(violations.isEmpty(), violations::toString);
    }

    private static void assertDependency(List<Dependency> violations, Class<?> origin, Class<?> target) {
        assertTrue(
            violations
                .stream()
                .anyMatch(
                    dependency -> dependency.getOriginClass().isEquivalentTo(origin)
                        && dependency.getTargetClass().isEquivalentTo(target)
                ),
            () -> origin.getName() + " -> " + target.getName() + ": " + violations
        );
    }

    private static void assertReported(List<String> details, Class<?> origin, Class<?> target) {
        assertTrue(
            details.stream().anyMatch(detail -> detail.contains(origin.getName()) && detail.contains(target.getName())),
            () -> origin.getName() + " -> " + target.getName() + ": " + details
        );
    }

    private static ArchRule moduleCycleRule() {
        return slices().matching(ROOT + ".(*)..").should().beFreeOfCycles();
    }

    private static String module(JavaClass type) {
        String packageName = type.getPackageName();
        return packageName.startsWith(ROOT + ".") ? packageName.substring(ROOT.length() + 1).split("\\.", 2)[0] : "";
    }

    private static String layer(JavaClass type) {
        String module = module(type);
        String prefix = ROOT + "." + module + ".";
        return module.isEmpty() || COMMON_PACKAGES.contains(module) || !type.getPackageName().startsWith(prefix)
            ? ""
            : type.getPackageName().substring(prefix.length()).split("\\.", 2)[0];
    }

    private static boolean inside(JavaClass type, String relativePackage) {
        return inPackage(type.getPackageName(), ROOT + "." + relativePackage);
    }

    private static boolean inPackage(String actual, String base) {
        return actual.equals(base) || actual.startsWith(base + ".");
    }
}
