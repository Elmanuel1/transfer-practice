package com.example.transfers.architecture

import net.sourceforge.pmd.cpd.CPDConfiguration
import net.sourceforge.pmd.cpd.CPDReport
import net.sourceforge.pmd.cpd.CpdAnalysis
import net.sourceforge.pmd.cpd.Match
import net.sourceforge.pmd.lang.LanguageRegistry
import spock.lang.Specification
import spock.lang.TempDir

import java.nio.file.Files
import java.nio.file.Path

/** Finds code that is written twice, in one module or in two. A shared class or method has to replace it. */
class RepeatedCodeSpec extends Specification {

    // A token is a word or a sign. This is about 5 lines of a call with many parts.
    static final int TOKENS = 60

    @TempDir
    Path folder

    def "no production code is written twice"() {
        given:
        def modules = Files.list(Path.of('').toAbsolutePath()).withCloseable { it.toList() }
        def sources = modules*.resolve('src/main/java').findAll { Files.isDirectory(it) }

        expect:
        sources.size() > 10
        repeats(sources).empty
    }

    def "a repeat in two files is found, with both places"() {
        given:
        ['One', 'Two'].each { name ->
            Files.writeString(folder.resolve("${name}.java"), """
                class $name {
                    int sum() {
                        return ${(1..TOKENS).join(' + ')};
                    }
                }
                """)
        }

        when:
        def found = repeats([folder])

        then:
        found.size() == 1
        found.first().contains('One.java:')
        found.first().contains('Two.java:')
    }

    private static List<String> repeats(List<Path> sources) {
        def settings = new CPDConfiguration(minimumTileSize: TOKENS, onlyRecognizeLanguage: LanguageRegistry.CPD.getLanguageById('java'))
        settings.inputPathList = sources
        List<String> found = []
        CpdAnalysis.create(settings).withCloseable { analysis ->
            analysis.performAnalysis { CPDReport report ->
                assert report.processingErrors.empty
                found = report.matches.collect { Match repeat -> repeat.collect { it.location.startPosToStringWithFile() }.join(' and ') }
            }
        }
        found
    }
}
