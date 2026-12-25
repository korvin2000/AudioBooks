package android.net;

import android.os.Parcel;
import java.lang.reflect.Field;
import java.util.List;

/**
 * An empty {@link Uri} for JVM tests that need a Media3 {@code DataSpec}: the SDK stub's constructor throws, so the
 * instance is made without one. In {@code android.net} because that constructor is package-private.
 */
public final class FakeUri extends Uri {

    private FakeUri() {
    }

    public static Uri create() {
        try {
            Class<?> unsafe = Class.forName("sun.misc.Unsafe");
            Field instance = unsafe.getDeclaredField("theUnsafe");
            instance.setAccessible(true);
            return (Uri) unsafe.getMethod("allocateInstance", Class.class).invoke(instance.get(null), FakeUri.class);
        } catch (ReflectiveOperationException e) {
            throw new AssertionError(e);
        }
    }

    @Override
    public String toString() {
        return "fake";
    }

    @Override
    public String getAuthority() {
        return null;
    }

    @Override
    public String getEncodedAuthority() {
        return null;
    }

    @Override
    public String getEncodedFragment() {
        return null;
    }

    @Override
    public String getEncodedPath() {
        return null;
    }

    @Override
    public String getEncodedQuery() {
        return null;
    }

    @Override
    public String getEncodedSchemeSpecificPart() {
        return null;
    }

    @Override
    public String getEncodedUserInfo() {
        return null;
    }

    @Override
    public String getFragment() {
        return null;
    }

    @Override
    public String getHost() {
        return null;
    }

    @Override
    public String getLastPathSegment() {
        return null;
    }

    @Override
    public String getPath() {
        return null;
    }

    @Override
    public String getQuery() {
        return null;
    }

    @Override
    public String getScheme() {
        return null;
    }

    @Override
    public String getSchemeSpecificPart() {
        return null;
    }

    @Override
    public String getUserInfo() {
        return null;
    }

    @Override
    public List<String> getPathSegments() {
        return null;
    }

    @Override
    public int getPort() {
        return -1;
    }

    @Override
    public boolean isHierarchical() {
        return true;
    }

    @Override
    public boolean isRelative() {
        return false;
    }

    @Override
    public Builder buildUpon() {
        return null;
    }

    @Override
    public int describeContents() {
        return 0;
    }

    @Override
    public void writeToParcel(Parcel out, int flags) {
    }
}
