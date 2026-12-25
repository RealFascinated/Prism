package cc.fascinated.prism;

import org.springframework.boot.SpringApplication;
import org.springframework.boot.autoconfigure.SpringBootApplication;
import org.springframework.boot.context.properties.ConfigurationPropertiesScan;

@SpringBootApplication
@ConfigurationPropertiesScan
public class PrismApplication {

	static void main(String[] arguments) {
		SpringApplication.run(PrismApplication.class, arguments);
	}
}
