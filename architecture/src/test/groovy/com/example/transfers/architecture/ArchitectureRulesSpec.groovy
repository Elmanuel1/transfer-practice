package com.example.transfers.architecture

import com.tngtech.archunit.core.domain.JavaClasses
import com.tngtech.archunit.core.domain.JavaModifier
import com.tngtech.archunit.core.importer.ClassFileImporter
import com.tngtech.archunit.core.importer.ImportOption
import com.tngtech.archunit.lang.ArchCondition
import com.tngtech.archunit.lang.ArchRule
import spock.lang.Shared
import spock.lang.Specification

import static com.tngtech.archunit.base.DescribedPredicate.not
import static com.tngtech.archunit.lang.syntax.ArchRuleDefinition.classes
import static com.tngtech.archunit.lang.syntax.ArchRuleDefinition.methods
import static com.tngtech.archunit.lang.syntax.ArchRuleDefinition.noClasses
import static com.tngtech.archunit.lang.syntax.ArchRuleDefinition.noFields
import static com.tngtech.archunit.lang.syntax.ArchRuleDefinition.noMethods
import static com.tngtech.archunit.library.GeneralCodingRules.NO_CLASSES_SHOULD_THROW_GENERIC_EXCEPTIONS
import static com.tngtech.archunit.library.GeneralCodingRules.NO_CLASSES_SHOULD_USE_FIELD_INJECTION
import static com.tngtech.archunit.library.GeneralCodingRules.OLD_DATE_AND_TIME_CLASSES_SHOULD_NOT_BE_USED
import static com.tngtech.archunit.library.dependencies.SlicesRuleDefinition.slices
import static com.example.transfers.architecture.ArchitectureRuleSupport.*

// The package layout is <base>.<layer>.<entity>. Shared code lives in <base>.exception, config, database or clients.
class ArchitectureRulesSpec extends Specification {

    static final String CRUD_VERBS = '(find|insert|update|upsert|save|delete|count|claim)([A-Z0-9].*)?'

    // Quotes and exchange rates move no money: one insert, and nothing else to save together with it.
    static final String WRITES_ALONE = /.*\.(QuoteRepository(Impl)?\.insert|ExchangeRateRepository(Impl)?\.insertAll)\(.*/

    @Shared
    JavaClasses production = new ClassFileImporter()
            .withImportOption(ImportOption.Predefined.DO_NOT_INCLUDE_TESTS)
            .importPackages(BASE_PACKAGE)
            .that(not(GENERATED)).that(not(MAPSTRUCT_IMPLEMENTATION))

    def "imports the classes of every module"() {
        expect:
        production.contain("${BASE_PACKAGE}.$name")

        where:
        name << System.getProperty('architecture.expectedClasses').tokenize(',')
    }

    def "#rule.description"() {
        when:
        rule.allowEmptyShould(true).check(production)

        then:
        noExceptionThrown()

        where:
        rule << RULES
    }

    static final List<ArchRule> RULES = [
            classes().should(liveInALayerAndEntityFolder())
                    .as('A class lives in <layer>.<entity>, with the layers apis, services, repositories and models'),

            classes().that(CONTROLLER).should(liveInItsEntityFolder('apis', 'Controller'))
                    .as('<Entity>Controller lives in apis.<entity>'),

            classes().that(SERVICE_NAMED_OR_PLACED).should(liveInItsEntityFolder('services', 'Service'))
                    .as('<Entity>Service lives in services.<entity>'),

            classes().that(REPOSITORY_NAMED_OR_PLACED).and(not(PART_OF_ANOTHER_ENTITY)).should(liveInItsEntityFolder('repositories', 'Repository'))
                    .as('<Entity>Repository lives in repositories.<entity>, or without a public interface in the folder of the entity it is part of'),

            noClasses().that(CONTROLLER).or(EVENT_CONSUMER)
                    .should().dependOnClassesThat(REPOSITORY)
                    .as('Controllers and event listeners do not depend on repositories'),

            noClasses().that(MODEL).should().dependOnClassesThat(OUTSIDE_THE_MODEL)
                    .as('The model does not depend on Spring, HTTP, JDBC, controllers, services or repositories'),

            noClasses().that(SERVICE).should().dependOnClassesThat(WEB)
                    .as('Services do not depend on controllers or web types'),

            noClasses().that(SERVICE).should().dependOnClassesThat(VENDOR_CLIENT)
                    .as('Services do not depend on HTTP or vendor client libraries; an adapter behind an interface does'),

            methods().that().areDeclaredInClassesThat(SERVICE_OR_REPOSITORY).and().arePublic()
                    .and().doNotHaveModifier(JavaModifier.SYNTHETIC).and().doNotHaveModifier(JavaModifier.BRIDGE)
                    .should(haveACallerWhenPublic())
                    .as('A public service or repository method is called from production code'),

            noClasses().should().callConstructorWhere(UNSUPPORTED_OPERATION)
                    .as('No UnsupportedOperationException; split the interface instead'),

            methods().that().areDeclaredInClassesThat(REPOSITORY).and().arePublic()
                    .and().doNotHaveModifier(JavaModifier.SYNTHETIC).and().doNotHaveModifier(JavaModifier.BRIDGE)
                    .should().haveNameMatching(CRUD_VERBS)
                    .as('Public repository methods are named find/insert/update/upsert/save/delete/count/claim'),

            classes().that(REPOSITORY).should(notDependOnServicesOrRepositoriesElsewhere())
                    .as('Repositories do not depend on services, or on repositories of another folder'),

            classes().should(notUseAnotherEntitysRepository())
                    .as("An entity folder reaches another entity's data through that entity's service, never its repository"),

            classes().that(SERVICE).should(useOnlyTheirOwnRepository())
                    .as("A service uses only its own entity's repository, and another entity through that entity's service"),

            classes().that(REPOSITORY_NAMED_OR_PLACED).should(beNamedForOneEntity('Repository'))
                    .as('A class in a repository package, or named for one, is <Entity>Repository or <Entity>RepositoryImpl with a singular entity'),

            classes().that(REPOSITORY_NAMED_OR_PLACED).should(sitBehindAnInterface('Repository'))
                    .as('Every repository class is an <Entity>RepositoryImpl that implements <Entity>Repository'),

            classes().that(SERVICE_NAMED_OR_PLACED).should(sitBehindAnInterface('Service'))
                    .as('Every service class is an <Entity>ServiceImpl that implements <Entity>Service'),

            classes().that(SERVICE).and().areNotInterfaces().should(useExactlyOneRepository())
                    .as('A service class uses exactly one repository'),

            noClasses().that(CONTROLLER).should().dependOnClassesThat().resideInAPackage(DATABASE_PACKAGE)
                    .as('Controllers do not open or pass on database transactions'),

            classes().that(SERVICE_NAMED_OR_PLACED).should(beNamedForOneEntity('Service'))
                    .as('A class in a service package, or named for one, is <Entity>Service or <Entity>ServiceImpl with a singular entity'),

            classes().that(REPOSITORY).should(haveOneVersionOfEachMethod())
                    .as('Repositories declare each method once, not with and without a DSLContext'),

            methods().that().doNotHaveModifier(JavaModifier.SYNTHETIC).and().doNotHaveModifier(JavaModifier.BRIDGE)
                    .should(notServeOneCallerInTheirOwnClass())
                    .as('A method used just once, by its own class, is inlined into its caller, whatever its visibility'),

            slices().matching("${BASE_PACKAGE}.(*)..").should().beFreeOfCycles()
                    .as('Layers have no dependency cycles'),

            noMethods().that().areDeclaredInClassesThat(REPOSITORY).and().arePublic().should().haveNameMatching('.*OrNull')
                    .as('No *OrNull repository methods; a lookup that may miss returns Optional'),

            noMethods().that().haveName('findById').should().haveRawReturnType(Optional)
                    .as('findById returns the entity and throws when it is missing'),

            noClasses().that(IN_SERVICE_PACKAGE)
                    .should().callConstructorWhere(RECORD_CONSTRUCTOR)
                    .orShould().callMethodWhere(RECORD_SETTER)
                    .as('Services do not build or set jOOQ records; mappers do'),

            methods().that().areDeclaredInClassesThat(REPOSITORY).and().arePublic()
                    .and().haveNameMatching('(insert|update|upsert|save|delete|claim).*|.*(ForUpdate|SkipLocked)')
                    .and().haveFullNameNotMatching(WRITES_ALONE)
                    .should(takeAnOpenTransaction())
                    .as('A repository method that locks or writes takes the open DbTransaction, except the inserts of a quote and of exchange rates'),

            noClasses().that().resideOutsideOfPackage(DATABASE_PACKAGE)
                    .should().dependOnClassesThat().resideInAPackage('org.springframework.transaction..')
                    .as('Only the database package opens transactions, so there is no @Transactional'),

            classes().that(DEPENDS_ON_DSL_CONTEXT).should(notUseTransactional())
                    .as('No @Transactional in classes that use DSLContext'),

            noMethods().that().areDeclaredInClassesThat(SERVICE_INTERFACE).should(ArchCondition.from(TAKES_DSL_CONTEXT))
                    .as('Service interface methods do not take a DSLContext'),

            NO_CLASSES_SHOULD_USE_FIELD_INJECTION.as('No field injection (@Autowired, @Value, @Inject, @Resource)'),

            classes().that().haveSimpleNameEndingWith('Impl')
                    .should().haveNameMatching('.*(Service|Repository)Impl')
                    .as('The Impl suffix is only for *ServiceImpl and *RepositoryImpl'),

            noFields().should().haveRawType(IMPL_CLASS)
                    .as('No fields typed with an *Impl class'),

            classes().should(notUseValueAnnotation())
                    .as('No @Value on constructors or methods, use @ConfigurationProperties'),

            NO_CLASSES_SHOULD_THROW_GENERIC_EXCEPTIONS.as('No Throwable, Exception or RuntimeException thrown raw'),

            classes().that().areAssignableTo(Throwable).should().resideInAPackage("${BASE_PACKAGE}.exception..")
                    .as('Exceptions live in the exception package'),

            OLD_DATE_AND_TIME_CLASSES_SHOULD_NOT_BE_USED.as('java.time, not Date, Calendar or java.sql time types'),

            classes().should(notInjectClock())
                    .as('No injected Clock or InstantSource; the time, or what reads it, is an argument'),

            noClasses().that().resideInAPackage("${BANK_PROXY}..").should().dependOnClassesThat(OF_AN_APP)
                    .as('The library of the proxies uses no class of an app'),

            classes().that().areAnnotatedWith(MAPSTRUCT_MAPPER).should().beInterfaces()
                    .as('MapStruct mappers are interfaces'),

            classes().that(SPRING_BEAN).should(haveAtMostFiveConstructorParameters())
                    .as('Spring beans have at most 5 constructor parameters'),

            noMethods().that().areDeclaredInClassesThat(SERVICE_TYPE).and().arePublic()
                    .and().haveNameMatching('(is|has|can)[A-Z].*')
                    .should().haveRawReturnType(BOOLEAN)
                    .as('Services have no isX/hasX/canX boolean methods; the model answers the question'),

            noClasses().that(not(MAPPER))
                    .should().dependOnClassesThat().resideInAPackage('tools.jackson..')
                    .as('Jackson (tools.jackson) is used only in mappers: a class named *Mapper or *Mappers, or a mapper package'),
    ]
}
