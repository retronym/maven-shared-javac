package modular;

import com.google.common.base.Joiner;
import org.slf4j.LoggerFactory;

public class Modular {
    public static void main(String[] args) {
        LoggerFactory.getLogger(Modular.class).info(Joiner.on(' ').join(args));
    }
}
