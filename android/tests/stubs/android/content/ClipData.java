package android.content;

public final class ClipData {
    private final Item item;

    private ClipData(CharSequence text) { item = new Item(text); }

    public static ClipData newPlainText(CharSequence label, CharSequence text) {
        return new ClipData(text);
    }

    public Item getItemAt(int index) {
        if (index != 0) throw new IndexOutOfBoundsException(index);
        return item;
    }

    public record Item(CharSequence text) {
        public CharSequence getText() { return text; }
    }
}
