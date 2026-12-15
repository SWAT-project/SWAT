package de.uzl.its.swat.instrument.springendpoint

import org.objectweb.asm.tree.AnnotationNode
import org.objectweb.asm.tree.ClassNode
import org.objectweb.asm.tree.MethodNode
import spock.lang.Specification

class SpringEndpointTransformerSpec extends Specification {

    def "the mapping annotations of Spring MVC and JAX-RS make an endpoint"() {
        expect:
        SpringEndpointTransformer.isRestEndpointAnnotation(desc) == endpoint

        where:
        desc                                                       | endpoint
        "Lorg/springframework/web/bind/annotation/GetMapping;"     | true
        "Lorg/springframework/web/bind/annotation/PatchMapping;"   | true
        "Ljavax/ws/rs/GET;"                                        | true
        "Ljavax/ws/rs/POST;"                                       | true
        "Ljakarta/ws/rs/PUT;"                                      | true
        "Ljakarta/ws/rs/DELETE;"                                   | true
        "Ljavax/ws/rs/Path;"                                       | false
        "Ljakarta/ws/rs/Produces;"                                 | false
        "Ljakarta/ws/rs/core/GET;"                                 | false
        "Lorg/springframework/web/bind/annotation/RequestParam;"   | false
    }

    def "a class has endpoints if it is a controller or has a JAX-RS resource method"() {
        given:
        ClassNode cn = new ClassNode()
        if (classAnnotation != null) cn.visibleAnnotations = [new AnnotationNode(classAnnotation)]
        MethodNode mn = new MethodNode()
        if (methodAnnotation != null) mn.visibleAnnotations = [new AnnotationNode(methodAnnotation)]
        cn.methods.add(mn)

        expect:
        SpringEndpointTransformer.hasEndpoints(cn) == endpoints

        where:
        classAnnotation                                                | methodAnnotation      | endpoints
        "Lorg/springframework/web/bind/annotation/RestController;"     | null                  | true
        "Ljakarta/ws/rs/Path;"                                         | "Ljakarta/ws/rs/GET;" | true
        null                                                           | "Ljavax/ws/rs/POST;"  | true
        "Ljavax/ws/rs/Path;"                                           | "Ljavax/ws/rs/Path;"  | false
        null                                                           | null                  | false
    }
}
