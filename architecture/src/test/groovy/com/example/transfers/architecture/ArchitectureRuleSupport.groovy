package com.example.transfers.architecture

import com.tngtech.archunit.base.DescribedPredicate
import com.tngtech.archunit.core.domain.JavaClass
import com.tngtech.archunit.core.domain.JavaClasses
import com.tngtech.archunit.core.domain.JavaConstructorCall
import com.tngtech.archunit.core.domain.JavaMethod
import com.tngtech.archunit.core.domain.JavaMethodCall
import com.tngtech.archunit.core.domain.JavaModifier
import com.tngtech.archunit.core.domain.properties.CanBeAnnotated
import com.tngtech.archunit.core.importer.ClassFileImporter
import com.tngtech.archunit.core.importer.ImportOption
import com.tngtech.archunit.lang.ArchCondition
import com.tngtech.archunit.lang.ConditionEvents
import com.tngtech.archunit.lang.SimpleConditionEvent

import java.util.function.Predicate

class ArchitectureRuleSupport {

    static final String BASE_PACKAGE = System.getProperty('architecture.basePackage')
    // Every app uses this one, whatever its base package.
    static final String DATABASE_PACKAGE = 'com.example.transfers.database'
    // The library that the proxy of every bank uses, and the shared modules it may use itself.
    static final String BANK_PROXY = 'com.example.bankproxy'
    static final List<String> SHARED_WITH_BANK_PROXY = [BANK_PROXY, 'com.example.bank.generated', DATABASE_PACKAGE,
                                                        'com.example.transfers.exception', 'com.example.transfers.models.currency',
                                                        'com.example.transfers.apis.request',
                                                        'com.example.transfers.config.Metrics',
                                                        'com.example.transfers.clients.ServiceBreaker', 'com.example.transfers.clients.BreakerConfig']
    // A shared module has callers in the apps with another base package.
    static final JavaClasses EVERY_APP = new ClassFileImporter()
            .withImportOption(ImportOption.Predefined.DO_NOT_INCLUDE_TESTS)
            .importPackages('com.example')
    static final List<String> LAYERS = ['apis', 'services', 'repositories', 'models']
    static final List<String> SHARED = ['exception', 'config', 'database', 'clients']
    static final String DSL_CONTEXT = 'org.jooq.DSLContext'
    static final String MAPSTRUCT_MAPPER = 'org.mapstruct.Mapper'
    static final String VALUE = 'org.springframework.beans.factory.annotation.Value'
    static final List<String> TRANSACTIONAL = [
            'org.springframework.transaction.annotation.Transactional',
            'jakarta.transaction.Transactional']

    static final DescribedPredicate<JavaClass> GENERATED = javaClass('generated code') {
        it.packageName.contains('.generated')
    }

    // MapStruct writes XMapperImpl next to the mapper, with @Autowired fields and record setters.
    static final DescribedPredicate<JavaClass> MAPSTRUCT_IMPLEMENTATION = javaClass('MapStruct implementations') {
        it.simpleName.contains('Impl') &&
                (it.rawInterfaces + (it.rawSuperclass.orElse(null) ?: [])).any { annotated(it, MAPSTRUCT_MAPPER) }
    }

    static final DescribedPredicate<JavaClass> REPOSITORY = javaClass('repositories') {
        it.packageName.startsWith(BASE_PACKAGE) && it.simpleName ==~ /.*Repository(Impl)?/
    }

    static final DescribedPredicate<JavaClass> SERVICE = javaClass('services') {
        it.packageName.startsWith(BASE_PACKAGE) && it.simpleName ==~ /.*Service(Impl)?/
    }

    static final DescribedPredicate<JavaClass> SERVICE_OR_REPOSITORY = javaClass('services and repositories') {
        SERVICE.test(it) || REPOSITORY.test(it)
    }

    static final DescribedPredicate<JavaClass> SERVICE_TYPE = javaClass('*Service types') {
        it.simpleName.endsWith('Service')
    }

    static final DescribedPredicate<JavaClass> SERVICE_INTERFACE = javaClass('service interfaces') {
        it.interface && it.simpleName.endsWith('Service')
    }

    static final DescribedPredicate<JavaClass> IN_SERVICE_PACKAGE = javaClass('classes in service packages') {
        it.packageName.split('\\.').any { it in ['service', 'services'] } && !annotated(it, MAPSTRUCT_MAPPER)
    }

    static final DescribedPredicate<JavaClass> REPOSITORY_NAMED_OR_PLACED = javaClass('repository classes') { JavaClass c ->
        c.topLevelClass && (c.packageName.split('\\.').any { it in ['repository', 'repositories'] } || REPOSITORY.test(c))
    }

    static final DescribedPredicate<JavaClass> SERVICE_NAMED_OR_PLACED = javaClass('service classes') { JavaClass c ->
        c.topLevelClass && (IN_SERVICE_PACKAGE.test(c) || SERVICE.test(c))
    }

    // A mapper's nested and anonymous classes (a TypeReference) count as the mapper.
    static final DescribedPredicate<JavaClass> MAPPER = javaClass('mappers and their nested classes') { JavaClass c ->
        def top = c
        while (top.enclosingClass.present) {
            top = top.enclosingClass.get()
        }
        top.simpleName.endsWith('Mapper') || top.simpleName.endsWith('Mappers') || top.packageName.split('\\.').contains('mapper')
    }

    static final DescribedPredicate<JavaClass> CONTROLLER = javaClass('controllers') {
        annotated(it, 'org.springframework.stereotype.Controller')
    }

    static final DescribedPredicate<JavaClass> EVENT_CONSUMER = javaClass('classes with @EventListener or @KafkaListener methods') {
        it.methods.any {
            annotated(it, 'org.springframework.context.event.EventListener') || annotated(it, 'org.springframework.kafka.annotation.KafkaListener')
        }
    }

    static final DescribedPredicate<JavaClass> MODEL = javaClass('model classes') {
        it.packageName.startsWith(BASE_PACKAGE) && it.packageName.split('\\.').any { part -> part in ['models', 'model', 'domain'] }
    }

    // Spring Data's mapping annotations (@Id, @Table) are allowed on a model.
    static final DescribedPredicate<JavaClass> OUTSIDE_THE_MODEL = javaClass('Spring, HTTP, JDBC, controllers, services or repositories') {
        (it.packageName.startsWith('org.springframework.') && !it.packageName.startsWith('org.springframework.data.')) ||
                ['jakarta.servlet', 'java.net.http', 'java.sql'].any { outside -> it.packageName.startsWith(outside) } ||
                CONTROLLER.test(it) || SERVICE.test(it) || REPOSITORY.test(it)
    }

    static final List<String> CLIENT_LIBRARIES = ['java.net.http', 'okhttp3', 'retrofit2', 'org.apache.hc', 'software.amazon.awssdk',
                                                  'com.google.cloud', 'com.azure', 'com.stripe', 'io.grpc', 'com.google.protobuf',
                                                  'com.example.ledger.generated', 'com.example.bank.generated']

    static final DescribedPredicate<JavaClass> VENDOR_CLIENT = javaClass('HTTP or vendor client libraries') {
        CLIENT_LIBRARIES.any { library -> it.packageName.startsWith(library) }
    }

    static final DescribedPredicate<JavaClass> OF_AN_APP = javaClass('classes of an app') {
        it.packageName.startsWith('com.example.') && !SHARED_WITH_BANK_PROXY.any { shared -> it.baseComponentType.name.startsWith(shared) }
    }

    static final DescribedPredicate<JavaClass> WEB = javaClass('controllers or web types') {
        CONTROLLER.test(it) || ['org.springframework.web', 'org.springframework.http', 'jakarta.servlet'].any { web ->
            it.packageName.startsWith(web)
        }
    }

    static final DescribedPredicate<JavaClass> SPRING_BEAN = javaClass('Spring beans') {
        annotated(it, 'org.springframework.stereotype.Component')
    }

    static final DescribedPredicate<JavaClass> DEPENDS_ON_DSL_CONTEXT = javaClass('classes that depend on DSLContext') {
        it.directDependenciesFromSelf.any { it.targetClass.name == DSL_CONTEXT }
    }

    static final DescribedPredicate<JavaClass> BOOLEAN = javaClass('boolean') {
        it.name in ['boolean', 'java.lang.Boolean']
    }

    static final DescribedPredicate<JavaClass> IMPL_CLASS = javaClass('a class named *Impl') {
        it.simpleName.endsWith('Impl')
    }

    static final DescribedPredicate<JavaMethod> TAKES_DSL_CONTEXT =
            DescribedPredicate.describe('take a DSLContext parameter', { JavaMethod method ->
                method.rawParameterTypes.any { it.name == DSL_CONTEXT }
            } as Predicate)

    static final DescribedPredicate<JavaConstructorCall> RECORD_CONSTRUCTOR =
            DescribedPredicate.describe('a jOOQ record constructor', { JavaConstructorCall call ->
                call.targetOwner.isAssignableTo('org.jooq.Record')
            } as Predicate)

    static final DescribedPredicate<JavaConstructorCall> UNSUPPORTED_OPERATION =
            DescribedPredicate.describe('an UnsupportedOperationException constructor', { JavaConstructorCall call ->
                call.targetOwner.name == 'java.lang.UnsupportedOperationException'
            } as Predicate)

    static final DescribedPredicate<JavaMethodCall> RECORD_SETTER =
            DescribedPredicate.describe('a jOOQ record set* method', { JavaMethodCall call ->
                call.targetOwner.isAssignableTo('org.jooq.Record') && call.name.startsWith('set')
            } as Predicate)

    // annotated or meta-annotated, by name, so a missing annotation class on the test classpath is not an error
    static boolean annotated(CanBeAnnotated element, String annotation) {
        element.isAnnotatedWith(annotation) || element.isMetaAnnotatedWith(annotation)
    }

    static DescribedPredicate<JavaClass> javaClass(String description, Closure<Boolean> test) {
        DescribedPredicate.describe(description, test as Predicate)
    }

    static ArchCondition<JavaClass> notDependOnServicesOrRepositoriesElsewhere() {
        classCondition('not depend on services or repositories of another folder') { JavaClass repository ->
            repository.directDependenciesFromSelf*.targetClass.unique().findAll { JavaClass target ->
                SERVICE.test(target) ||
                        (REPOSITORY.test(target) && target.packageName != repository.packageName)
            }.collect { "${repository.name} depends on ${it.name} in ${repository.sourceCodeLocation}" }
        }
    }

    static ArchCondition<JavaClass> notUseAnotherEntitysRepository() {
        classCondition("not use another entity's repository") { JavaClass javaClass ->
            def from = entityFolder(javaClass.packageName)
            javaClass.directDependenciesFromSelf*.targetClass.unique().findAll { JavaClass target ->
                REPOSITORY.test(target) && from && entityFolder(target.packageName) != from
            }.collect { "${javaClass.name} uses ${it.name} in ${javaClass.sourceCodeLocation}" }
        }
    }

    static ArchCondition<JavaClass> useOnlyTheirOwnRepository() {
        classCondition("use only their own entity's repository") { JavaClass service ->
            service.directDependenciesFromSelf*.targetClass.unique().findAll { JavaClass target ->
                REPOSITORY.test(target) && entity(target, 'Repository') != entity(service, 'Service')
            }.collect { "${service.name} uses ${it.name} in ${service.sourceCodeLocation}" }
        }
    }

    static ArchCondition<JavaClass> useExactlyOneRepository() {
        classCondition('use exactly one repository') { JavaClass service ->
            def used = service.directDependenciesFromSelf*.targetClass.unique().findAll { REPOSITORY.test(it) }*.name
            used.size() == 1 ? [] : ["${service.name} uses ${used.size()} repositories $used in ${service.sourceCodeLocation}"]
        }
    }

    static ArchCondition<JavaClass> sitBehindAnInterface(String kind) {
        classCondition("be an interface, or an Impl of its own <Entity>$kind interface") { JavaClass c ->
            def ownInterface = c.simpleName.endsWith('Impl') && c.rawInterfaces.any { it.simpleName == entity(c, kind) + kind }
            c.interface || ownInterface ? [] : ["${c.name} has no interface of its own in ${c.sourceCodeLocation}"]
        }
    }

    static ArchCondition<JavaClass> liveInALayerAndEntityFolder() {
        classCondition('live in <layer>.<entity>') { JavaClass c ->
            def folders = folders(c.packageName)
            def shared = folders.empty || folders.first() in SHARED
            shared || (folders.size() == 2 && folders.first() in LAYERS) ? []
                    : ["${c.name} is not in <layer>.<entity>, with a layer from $LAYERS, in ${c.sourceCodeLocation}"]
        }
    }

    // Its interface is not public, so only the folder of that entity can use it.
    static final DescribedPredicate<JavaClass> PART_OF_ANOTHER_ENTITY = javaClass('repositories that are part of another entity') {
        def contract = it.interface ? it : it.rawInterfaces.find { REPOSITORY.test(it) }
        contract && !contract.modifiers.contains(JavaModifier.PUBLIC)
    }

    // LedgerService lives in services.ledger.
    static ArchCondition<JavaClass> liveInItsEntityFolder(String layer, String kind) {
        classCondition("live in $layer.<entity>") { JavaClass c ->
            def expected = "${BASE_PACKAGE}.$layer.${entity(c, kind).toLowerCase()}".toString()
            c.packageName == expected ? [] : ["${c.name} is not in $expected in ${c.sourceCodeLocation}"]
        }
    }

    static String entity(JavaClass javaClass, String kind) {
        javaClass.simpleName.replaceFirst("${kind}(Impl)?\$", '')
    }

    static ArchCondition<JavaClass> notUseTransactional() {
        classCondition('not use @Transactional') { JavaClass javaClass ->
            def annotatedClass = TRANSACTIONAL.any { javaClass.isAnnotatedWith(it) } ? [javaClass.name] : []
            def annotatedMethods = javaClass.methods.findAll { method -> TRANSACTIONAL.any { method.isAnnotatedWith(it) } }
                    .collect { it.fullName }
            (annotatedClass + annotatedMethods).collect { "$it is @Transactional in ${javaClass.sourceCodeLocation}" }
        }
    }

    static ArchCondition<JavaClass> notUseValueAnnotation() {
        classCondition('not use @Value on constructors or methods') { JavaClass javaClass ->
            javaClass.codeUnits.findAll { unit ->
                unit.isAnnotatedWith(VALUE) || unit.parameters.any { it.isAnnotatedWith(VALUE) }
            }.collect { "${it.fullName} uses @Value in ${javaClass.sourceCodeLocation}" }
        }
    }

    static ArchCondition<JavaClass> haveAtMostFiveConstructorParameters() {
        classCondition('have at most 5 constructor parameters') { JavaClass javaClass ->
            javaClass.constructors.findAll { it.rawParameterTypes.size() > 5 }
                    .collect { "${it.fullName} has ${it.rawParameterTypes.size()} parameters in ${javaClass.sourceCodeLocation}" }
        }
    }

    private static final List<String> CLOCKS = ['java.time.Clock', 'java.time.InstantSource']

    static ArchCondition<JavaClass> notInjectClock() {
        classCondition('not inject a clock') { JavaClass javaClass ->
            def fields = javaClass.fields.findAll { it.rawType.name in CLOCKS }*.fullName
            def constructors = javaClass.constructors.findAll { constructor ->
                constructor.rawParameterTypes.any { it.name in CLOCKS }
            }*.fullName
            (fields + constructors).collect { "$it takes a clock in ${javaClass.sourceCodeLocation}" }
        }
    }

    // An entity name ending in s is plural unless it ends in ss, us or is (Address, Status, Analysis).
    static ArchCondition<JavaClass> beNamedForOneEntity(String kind) {
        classCondition("be named <Entity>$kind or <Entity>${kind}Impl, with a singular entity") { JavaClass c ->
            def name = c.simpleName =~ "^([A-Z][A-Za-z0-9]*)${kind}(Impl)?\$"
            name.matches() && !(name.group(1) ==~ /.*[^siu]s/) ? []
                    : ["${c.name} is not named <Entity>$kind or <Entity>${kind}Impl with a singular entity in ${c.sourceCodeLocation}"]
        }
    }

    static ArchCondition<JavaClass> haveOneVersionOfEachMethod() {
        classCondition('declare each method once, not with and without a DSLContext') { JavaClass repository ->
            repository.methods.groupBy { it.name }.findAll { name, overloads ->
                def withDsl = overloads.findAll { TAKES_DSL_CONTEXT.test(it) }
                withDsl && withDsl.size() < overloads.size()
            }.collect { name, overloads -> "${repository.name}.$name exists with and without a DSLContext in ${repository.sourceCodeLocation}" }
        }
    }

    // A method that overrides, or that a framework calls through an annotation, has no caller to find.
    static ArchCondition<JavaMethod> haveACallerWhenPublic() {
        new ArchCondition<JavaMethod>('be called from production code') {
            @Override
            void check(JavaMethod method, ConditionEvents events) {
                if (!overridesAParent(method) && method.annotations.empty && method.accessesToSelf.empty) {
                    events.add(SimpleConditionEvent.violated(method, "${method.fullName} is never called in ${method.sourceCodeLocation}"))
                }
            }
        }
    }

    static ArchCondition<JavaMethod> takeAnOpenTransaction() {
        new ArchCondition<JavaMethod>('take the open DbTransaction') {
            @Override
            void check(JavaMethod method, ConditionEvents events) {
                if (!method.rawParameterTypes.any { it.name == "${DATABASE_PACKAGE}.DbTransaction" }) {
                    events.add(SimpleConditionEvent.violated(method, "${method.fullName} takes no DbTransaction in ${method.sourceCodeLocation}"))
                }
            }
        }
    }

    // One use by another class is that class's need. One use by its own class is a piece of the caller with a name.
    static ArchCondition<JavaMethod> notServeOneCallerInTheirOwnClass() {
        new ArchCondition<JavaMethod>('not be used just once, by their own class') {
            @Override
            void check(JavaMethod method, ConditionEvents events) {
                def callers = EVERY_APP.get(method.owner.name).methods.find { it.fullName == method.fullName }.accessesToSelf
                if (callers.size() == 1 && callers.first().originOwner.name == method.owner.name
                        && !writtenByTheCompiler(method) && !overridesAParent(method) && method.annotations.empty) {
                    events.add(SimpleConditionEvent.violated(method,
                            "${method.fullName} is only called from ${callers.first().origin.fullName} in ${method.sourceCodeLocation}"))
                }
            }
        }
    }

    static boolean overridesAParent(JavaMethod method) {
        def signatures = ([method] + bridgesTo(method)).collect { it.rawParameterTypes*.name }
        (method.owner.allRawInterfaces + method.owner.allRawSuperclasses).any { parent ->
            parent.methods.any {
                it.name == method.name && it.rawParameterTypes*.name in signatures && isInherited(it, method.owner)
            }
        }
    }

    // For an override of a generic parent's handle(T), the compiler adds a handle(Object) that calls it.
    static Collection<JavaMethod> bridgesTo(JavaMethod method) {
        method.owner.methods.findAll { bridge ->
            JavaModifier.BRIDGE in bridge.modifiers && bridge.methodCallsFromSelf.any {
                it.target.name == method.name && it.target.owner == method.owner &&
                        it.target.rawParameterTypes*.name == method.rawParameterTypes*.name
            }
        }
    }

    static boolean isInherited(JavaMethod method, JavaClass child) {
        def modifiers = method.modifiers
        !(JavaModifier.PRIVATE in modifiers) && !(JavaModifier.STATIC in modifiers) &&
                (JavaModifier.PUBLIC in modifiers || JavaModifier.PROTECTED in modifiers
                        || method.owner.packageName == child.packageName)
    }

    // The accessors of a record, and values() and valueOf() of an enum.
    static boolean writtenByTheCompiler(JavaMethod method) {
        def owner = method.owner
        (owner.record && method.rawParameterTypes.empty && owner.fields.any { it.name == method.name }) ||
                (owner.enum && method.name == 'values' && method.rawParameterTypes.empty) ||
                (owner.enum && method.name == 'valueOf' && method.rawParameterTypes*.name == [String.name])
    }

    // The package segments after the base package; empty for the base package itself.
    static List<String> folders(String packageName) {
        packageName.startsWith("${BASE_PACKAGE}.") ? packageName.substring(BASE_PACKAGE.length() + 1).tokenize('.') : []
    }

    // The entity folder of a class in a layer; null for shared code.
    static String entityFolder(String packageName) {
        def folders = folders(packageName)
        folders.size() > 1 && folders.first() in LAYERS ? folders[1] : null
    }

    static ArchCondition<JavaClass> classCondition(String description, Closure<List<String>> violations) {
        new ArchCondition<JavaClass>(description) {
            @Override
            void check(JavaClass javaClass, ConditionEvents events) {
                violations(javaClass).each { events.add(SimpleConditionEvent.violated(javaClass, it.toString())) }
            }
        }
    }
}
