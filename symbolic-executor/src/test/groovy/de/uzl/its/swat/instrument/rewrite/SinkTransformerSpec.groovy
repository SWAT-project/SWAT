package de.uzl.its.swat.instrument.rewrite

import de.uzl.its.cfg.sinks.SinkList
import de.uzl.its.sinkcheck.SinkChecks
import org.objectweb.asm.ClassReader
import org.objectweb.asm.util.CheckClassAdapter
import spock.lang.Shared
import spock.lang.Specification

import javax.tools.ToolProvider
import java.lang.reflect.InvocationTargetException
import java.nio.file.Files
import java.nio.file.Path

/**
 * The sink rewrite (SinkTransformer): a check before each listed call, for static, virtual,
 * interface and constructor calls (also super(...)), with one- and two-slot arguments around the
 * checked one; method references to sinks go through a bridge. The rewritten class verifies,
 * computes what the original computes on benign arguments, throws the marker on attacks, and the
 * rewrite is deterministic.
 */
class SinkTransformerSpec extends Specification {

    static final String SOURCE = '''
import java.io.File;
import java.nio.file.*;
import java.util.function.*;
public class SinkSample {
  public static class Db {
    public static String query(long a, String sql, double b) { return a + ":" + sql + ":" + b; }
  }
  public static class MyFile extends File {
    public MyFile(String s) { super(s); }
  }
  public static String file(String s) { return new File(s).getPath(); }
  public static String child(String s) { return new File(new File("/srv"), s).getPath(); }
  public static String paths(String s) { return Paths.get("/srv", s).toString(); }
  public static String resolve(String s) { Path p = Paths.get("/srv"); return p.resolve(s).toString(); }
  public static String wide(String s) { long x = 7; double y = 2.5; return Db.query(x, s, y); }
  public static String sup(String s) { return new MyFile(s).getPath(); }
  public static String ctorRef(String s) { Function<String, File> f = File::new; return f.apply(s).getPath(); }
  public static String boundRef(String s) { Path base = Paths.get("/srv"); Function<String, Path> f = base::resolve; return f.apply(s).toString(); }
  public static String unboundRef(String s) { BiFunction<Path, String, Path> f = Path::resolve; return f.apply(Paths.get("/srv"), s).toString(); }
  public static String sql(String s) { return Db.query(1, "SELECT * FROM t WHERE n = '" + s + "'", 0.5); }
}
'''

    static final String LIST = SinkList.DEFAULT_TEXT + '''
SinkSample$Db.query(JLjava/lang/String;D)Ljava/lang/String;  sql  1
'''

    @Shared Path work
    @Shared Map<String, byte[]> original = [:]
    @Shared Map<String, byte[]> rewritten = [:]
    @Shared SinkTransformer transformer

    def setupSpec() {
        work = Files.createTempDirectory('sink-transformer-spec')
        Files.writeString(work.resolve('SinkSample.java'), SOURCE)
        assert ToolProvider.getSystemJavaCompiler().run(null, null, null,
                '--release', '11', '-g', '-d', work.toString(), work.resolve('SinkSample.java').toString()) == 0
        transformer = new SinkTransformer(SinkList.parse(LIST, 'spec'))
        ['SinkSample', 'SinkSample$Db', 'SinkSample$MyFile'].each { name ->
            original[name] = Files.readAllBytes(work.resolve(name + '.class'))
            rewritten[name] = transformer.transform(getClass().classLoader, name, null, null, original[name]) ?: original[name]
        }
    }

    def cleanupSpec() {
        work?.toFile()?.deleteDir()
    }

    Class<?> load(Map<String, byte[]> classes) {
        Path dir = Files.createTempDirectory(work, 'load')
        classes.each { name, bytes -> Files.write(dir.resolve(name + '.class'), bytes) }
        new URLClassLoader([dir.toUri().toURL()] as URL[], getClass().classLoader).loadClass('SinkSample')
    }

    static String call(Class<?> c, String method, String arg) {
        try {
            return c.getMethod(method, String).invoke(null, arg)
        } catch (InvocationTargetException e) {
            throw e.cause
        }
    }

    def "the rewritten classes verify, and a class without sinks is left alone"() {
        expect:
        rewritten['SinkSample'] != original['SinkSample']
        rewritten['SinkSample$MyFile'] != original['SinkSample$MyFile']
        transformer.transform(getClass().classLoader, 'SinkSample$Db', null, null, original['SinkSample$Db']) == null
        ['SinkSample', 'SinkSample$MyFile'].every { verify(rewritten[it]) == '' }
    }

    def "benign arguments compute what the original computes"() {
        given:
        Class<?> before = load(original)
        Class<?> after = load(rewritten)

        expect:
        call(after, method, 'data.txt') == call(before, method, 'data.txt')

        where:
        method << ['file', 'child', 'paths', 'resolve', 'wide', 'sup', 'ctorRef', 'boundRef', 'unboundRef', 'sql']
    }

    def "an attack is a violation, before the sink runs"() {
        given:
        Class<?> after = load(rewritten)

        when:
        call(after, method, attack)

        then:
        AssertionError e = thrown()
        e.message.startsWith(SinkChecks.MARKER + ': ' + kind + ' at ' + sink)

        where:
        method       | attack       | kind   | sink
        'file'       | '/PWN'       | 'path' | 'java/io/File.<init>(Ljava/lang/String;)V in SinkSample.file line '
        'child'      | '../PWN'     | 'subpath' | 'java/io/File.<init>(Ljava/io/File;Ljava/lang/String;)V in SinkSample.child line '
        'paths'      | '../PWN'     | 'path' | 'java/nio/file/Paths.get(Ljava/lang/String;[Ljava/lang/String;)Ljava/nio/file/Path; in SinkSample.paths line '
        'resolve'    | '../PWN'     | 'path' | 'java/nio/file/Path.resolve(Ljava/lang/String;)Ljava/nio/file/Path; in SinkSample.resolve line '
        'wide'       | 'x OR PWN'   | 'sql'  | 'SinkSample$Db.query(JLjava/lang/String;D)Ljava/lang/String; in SinkSample.wide line '
        'sup'        | '/PWN'       | 'path' | 'java/io/File.<init>(Ljava/lang/String;)V in SinkSample$MyFile.<init> line '
        'ctorRef'    | '/PWN'       | 'path' | 'java/io/File.<init>(Ljava/lang/String;)V in SinkSample.ctorRef line '
        'boundRef'   | '../PWN'     | 'path' | 'java/nio/file/Path.resolve(Ljava/lang/String;)Ljava/nio/file/Path; in SinkSample.boundRef line '
        'unboundRef' | '../PWN'     | 'path' | 'java/nio/file/Path.resolve(Ljava/lang/String;)Ljava/nio/file/Path; in SinkSample.unboundRef line '
        'sql'        | "x' OR PWN --" | 'sql' | 'SinkSample$Db.query(JLjava/lang/String;D)Ljava/lang/String; in SinkSample.sql line '
    }

    def "method references go through bridges"() {
        given:
        def methods = new ClassReader(rewritten['SinkSample']).with { r ->
            def names = []
            r.accept(new org.objectweb.asm.ClassVisitor(org.objectweb.asm.Opcodes.ASM9) {
                @Override
                org.objectweb.asm.MethodVisitor visitMethod(int a, String n, String d, String s, String[] e) {
                    names << n + d
                    null
                }
            }, 0)
            names
        }

        expect:
        methods.findAll { it.startsWith(SinkTransformer.BRIDGE_PREFIX) } == [
                'swat$sink$0(Ljava/lang/String;)Ljava/io/File;',
                'swat$sink$1(Ljava/nio/file/Path;Ljava/lang/String;)Ljava/nio/file/Path;',
                'swat$sink$2(Ljava/nio/file/Path;Ljava/lang/String;)Ljava/nio/file/Path;']
    }

    def "the rewrite is deterministic"() {
        expect:
        new SinkTransformer(SinkList.parse(LIST, 'spec')).transform(getClass().classLoader, 'SinkSample', null, null,
                original['SinkSample']) == rewritten['SinkSample']
    }

    def "without sinks configured there is no sink step and the hash is unchanged"() {
        expect:
        SinkTransformer.configured() == null
        !Rewrites.steps().any { it instanceof SinkTransformer }
    }

    static String verify(byte[] cls) {
        def sw = new StringWriter()
        CheckClassAdapter.verify(new ClassReader(cls), SinkTransformerSpec.classLoader, false, new PrintWriter(sw))
        return sw.toString()
    }
}
