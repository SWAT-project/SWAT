import java.util.function.IntUnaryOperator;

/** Loaded by a class loader of its own (see Main). */
public class Plugin implements IntUnaryOperator {
    @Override
    public int applyAsInt(int v) {
        Box b = new Box();
        b.v = v;
        return b.v;
    }
}
