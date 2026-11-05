package banking.configservice;

import org.junit.jupiter.api.Test;
import org.springframework.boot.test.context.SpringBootTest;

@SpringBootTest(properties = "spring.cloud.config.server.native.search-locations=classpath:/config-repo/")
class ConfigServiceApplicationTests {

    @Test
    void contextLoads() {
    }

}
