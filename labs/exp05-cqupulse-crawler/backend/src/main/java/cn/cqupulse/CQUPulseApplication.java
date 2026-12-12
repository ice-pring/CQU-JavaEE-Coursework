package cn.cqupulse;

import org.springframework.boot.SpringApplication;
import org.springframework.boot.autoconfigure.SpringBootApplication;
import org.springframework.boot.autoconfigure.security.servlet.UserDetailsServiceAutoConfiguration;
import org.springframework.scheduling.annotation.EnableScheduling;

/**
 * CQU Pulse（重大脉动）后端启动类。
 * 排除 {@link UserDetailsServiceAutoConfiguration} 以避免生成默认内存用户（认证由自定义数据库 RBAC 接管）；
 * 启用 {@link EnableScheduling} 驱动后台定时增量采集。
 */
@SpringBootApplication(exclude = UserDetailsServiceAutoConfiguration.class)
@EnableScheduling
public class CQUPulseApplication {

  public static void main(String[] args) {
    SpringApplication.run(CQUPulseApplication.class, args);
  }
}
