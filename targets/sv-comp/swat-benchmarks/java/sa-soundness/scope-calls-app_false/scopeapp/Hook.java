package scopeapp;

public class Hook {
    public static int input;

    public static void check() {
        if (input > 1000 && input < 100000) assert false;
    }
}
