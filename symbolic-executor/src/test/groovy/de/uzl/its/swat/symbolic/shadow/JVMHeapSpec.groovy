package de.uzl.its.swat.symbolic.shadow

import de.uzl.its.swat.symbolic.value.PlaceHolder
import de.uzl.its.swat.symbolic.value.reference.ObjectValue
import org.sosy_lab.common.ShutdownManager
import org.sosy_lab.common.configuration.Configuration
import org.sosy_lab.common.log.BasicLogManager
import org.sosy_lab.java_smt.SolverContextFactory
import org.sosy_lab.java_smt.api.SolverContext
import spock.lang.Specification

/**
 * The shadow heap is keyed by identity hash, but returns a shadow only for the object it was
 * stored for (a weak reference): objects that share a hash keep their own shadows, and a
 * collected object's shadow is dropped. A shadow stored without its object matches by class.
 */
class JVMHeapSpec extends Specification {

    def heap = new JVMHeap()

    def "a shadow is returned only for its own object"() {
        given:
        def a = new Object()
        def b = new Object()
        def va = new PlaceHolder(false)
        heap.put(7, va, a)

        expect:
        heap.get(7, a).is(va)
        heap.get(7, b) == null
        heap.get(8, a) == null
    }

    def "objects that share a hash keep their own shadows"() {
        given:
        def a = new Object()
        def b = new Object()
        def va = new PlaceHolder(false)
        def vb = new PlaceHolder(false)
        heap.put(7, va, a)
        heap.put(7, vb, b)

        expect:
        heap.get(7, a).is(va)
        heap.get(7, b).is(vb)
        heap.values().size() == 2

        when: "a shadow is replaced"
        def va2 = new PlaceHolder(false)
        heap.put(7, va2, a)

        then:
        heap.get(7, a).is(va2)
        heap.get(7, b).is(vb)
        heap.values().size() == 2
    }

    def "without the object, a lookup takes the latest live shadow of the hash"() {
        given:
        def a = new Object()
        def va = new PlaceHolder(false)
        heap.put(7, va, a)

        expect:
        heap.get(7, null).is(va)
    }

    def "a shadow stored without its object matches its class only, and is bound to the first match"() {
        given:
        def context = SolverContextFactory.createSolverContext(
                Configuration.defaultConfiguration(),
                BasicLogManager.create(Configuration.defaultConfiguration()),
                ShutdownManager.create().getNotifier(),
                SolverContextFactory.Solvers.Z3)
        def shadow = new ObjectValue(context, 7)
        shadow.className = "java/lang/StringBuilder"
        heap.put(7, shadow, null)
        def other = new Object()
        def sb = new StringBuilder()
        def sb2 = new StringBuilder()

        expect:
        heap.get(7, other) == null
        heap.get(7, sb).is(shadow)
        heap.get(7, sb).is(shadow)
        heap.get(7, sb2) == null

        cleanup:
        context.close()
    }

    def "the shadow of a collected object is dropped"() {
        given:
        heap.put(7, new PlaceHolder(false), new Object())
        def kept = new Object()
        heap.put(7, new PlaceHolder(false), kept)

        when: "best effort: wait for the collector to clear the reference"
        for (int i = 0; i < 50 && heap.values().size() > 1; i++) {
            System.gc()
            Thread.sleep(20)
        }

        then:
        heap.values().size() == 1
        heap.get(7, kept) != null
    }
}
