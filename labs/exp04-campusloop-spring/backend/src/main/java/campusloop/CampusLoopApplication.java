package campusloop;

import org.springframework.boot.SpringApplication;
import org.springframework.boot.autoconfigure.SpringBootApplication;
import org.springframework.boot.autoconfigure.security.servlet.UserDetailsServiceAutoConfiguration;

@SpringBootApplication(exclude = UserDetailsServiceAutoConfiguration.class)
public class CampusLoopApplication {
  // 程序入口交给 Spring Boot 装配 Web 容器和 CampusLoop 的业务组件。
  public static void main(String[] args) {
    SpringApplication.run(CampusLoopApplication.class, args);
  }
}
