package org.owasp.benchmark.helpers;

/** The original loads thing.properties (thing=Thing2) and creates the class by reflection. */
public class ThingFactory {
    public static ThingInterface createThing() {
        return new Thing2();
    }
}
