package app.naghola.proxy;

import android.content.Context;

public interface CoreBridge {
    interface Hooks {
        Context context();
        void protect(int descriptor) throws Exception;
        int tunnel(int mtu) throws Exception;
    }

    void setup(Context context) throws Exception;
    String version();
    void validate(String configuration) throws Exception;
    void start(String configuration, Hooks hooks) throws Exception;
    void close();
}
