package de.uzl.its.swat.symbolic.shadow;

import de.uzl.its.swat.symbolic.value.Value;
import de.uzl.its.swat.symbolic.value.reference.ObjectValue;
import de.uzl.its.swat.symbolic.value.reference.array.AbstractArrayValue;
import de.uzl.its.swat.symbolic.value.reference.array.ObjectArrayValue;
import de.uzl.its.swat.symbolic.value.reference.lang.BoxedValue;
import de.uzl.its.swat.symbolic.value.reference.lang.StringValue;

import java.lang.ref.Reference;
import java.lang.ref.ReferenceQueue;
import java.lang.ref.WeakReference;
import java.util.ArrayList;
import java.util.Collection;
import java.util.Collections;
import java.util.HashMap;
import java.util.List;
import java.util.Map;

/**
 * The shadows of the objects SWAT has seen, by the object's address (its identity hash code).
 *
 * <p>An identity hash is not an identity: two live objects can share it, and a dead object's hash
 * can come back for a new one. So each shadow is stored with a weak reference to its object, and
 * {@link #get} returns it only for that very object; a shadow whose object was collected is
 * dropped. Objects that share a hash each keep their shadow. A shadow stored without its object
 * (the caller does not have it) matches any object of its class, as every shadow did before, and
 * is bound to the first object it is returned for.
 */
public class JVMHeap {

    private static final class Entry extends WeakReference<Object> {
        final int hash;
        /** Whether the entry was stored with its object (otherwise get() is always null). */
        final boolean bound;
        Value<?, ?> value;
        Entry next;

        Entry(int hash, Object concrete, Value<?, ?> value, ReferenceQueue<Object> queue, Entry next) {
            super(concrete, concrete == null ? null : queue);
            this.hash = hash;
            this.bound = concrete != null;
            this.value = value;
            this.next = next;
        }
    }

    private final Map<Integer, Entry> buckets = new HashMap<>();
    private final ReferenceQueue<Object> collected = new ReferenceQueue<>();

    /**
     * Stores the shadow of an object.
     *
     * @param hashCode the object's identity hash code
     * @param value its shadow
     * @param concrete the object, or null if the caller does not have it
     */
    public void put(int hashCode, Value<?, ?> value, Object concrete) {
        purge();
        Entry head = buckets.get(hashCode);
        for (Entry e = head; e != null; e = e.next) {
            if (concrete != null ? e.bound && e.get() == concrete : !e.bound) {
                e.value = value;
                return;
            }
        }
        buckets.put(hashCode, new Entry(hashCode, concrete, value, collected, head));
    }

    /**
     * The shadow of an object, or null if there is none for that object.
     *
     * @param hashCode the object's identity hash code
     * @param concrete the object; if null (the caller does not have it), the latest shadow stored
     *     for the hash whose object is alive
     */
    public Value<?, ?> get(int hashCode, Object concrete) {
        purge();
        Entry head = buckets.get(hashCode);
        if (concrete == null) {
            for (Entry e = head; e != null; e = e.next) {
                if (!e.bound || e.get() != null) {
                    return e.value;
                }
            }
            return null;
        }
        Entry unbound = null;
        for (Entry e = head; e != null; e = e.next) {
            if (e.bound) {
                if (e.get() == concrete) {
                    return e.value;
                }
            } else if (unbound == null) {
                unbound = e;
            }
        }
        if (unbound != null && matches(unbound.value, concrete)) {
            // Bind it, so that another object with this hash does not get it
            Value<?, ?> value = unbound.value;
            buckets.put(hashCode, new Entry(hashCode, concrete, value, collected, remove(head, unbound)));
            return value;
        }
        return null;
    }

    /** The shadows of the objects that are still alive (and those stored without their object). */
    public Collection<Value<?, ?>> values() {
        purge();
        List<Value<?, ?>> values = new ArrayList<>();
        for (Entry head : buckets.values()) {
            for (Entry e = head; e != null; e = e.next) {
                if (!e.bound || e.get() != null) {
                    values.add(e.value);
                }
            }
        }
        return Collections.unmodifiableList(values);
    }

    /** Whether a shadow stored without its object can stand for {@code concrete}. */
    static boolean matches(Value<?, ?> shadow, Object concrete) {
        if (shadow instanceof StringValue s) {
            return concrete instanceof String && concrete.equals(s.concrete);
        }
        if (shadow instanceof ObjectValue<?, ?> ov && ov.className != null && !(ov instanceof BoxedValue<?>)
                && !(ov instanceof AbstractArrayValue<?, ?, ?, ?, ?>) && !(ov instanceof ObjectArrayValue)) {
            return ov.className.replace('.', '/').equals(concrete.getClass().getName().replace('.', '/'));
        }
        return true;
    }

    /** Drops the entries whose objects were collected. */
    private void purge() {
        for (Reference<?> r; (r = collected.poll()) != null; ) {
            Entry dead = (Entry) r;
            Entry head = buckets.get(dead.hash);
            Entry rest = remove(head, dead);
            if (rest == null) {
                buckets.remove(dead.hash);
            } else if (rest != head) {
                buckets.put(dead.hash, rest);
            }
        }
    }

    /** The chain without {@code target}; entries are relinked in place. */
    private static Entry remove(Entry head, Entry target) {
        Entry prev = null;
        for (Entry e = head; e != null; prev = e, e = e.next) {
            if (e == target) {
                if (prev == null) {
                    return e.next;
                }
                prev.next = e.next;
                return head;
            }
        }
        return head;
    }
}
