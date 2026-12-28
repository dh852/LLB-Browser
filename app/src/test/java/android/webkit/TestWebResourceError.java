package android.webkit;

/** Lives in this package because the constructor of {@link WebResourceError} is not public. */
public class TestWebResourceError extends WebResourceError {
    private final int code;

    public TestWebResourceError(int code) {
        this.code = code;
    }

    @Override
    public int getErrorCode() {
        return code;
    }

    @Override
    public CharSequence getDescription() {
        return "";
    }
}
