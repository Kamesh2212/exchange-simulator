package banking.marketdataservice;

import org.junit.jupiter.api.Test;
import org.springframework.boot.test.context.SpringBootTest;

@SpringBootTest(properties = {
        "spring.datasource.url=jdbc:postgresql://localhost/test",
        "spring.datasource.username=test",
        "spring.datasource.password=test",
        "spring.datasource.driver-class-name=org.postgresql.Driver",
        "spring.jpa.hibernate.ddl-auto=none",
        "spring.jpa.database-platform=org.hibernate.dialect.PostgreSQLDialect",
        "spring.data.redis.host=localhost",
        "spring.data.redis.port=6379",
        "spring.config.import=optional:configserver:",
        "eureka.client.enabled=false"
})
class MarketDataServiceApplicationTests {

    @Test
    void contextLoads() {
    }
}