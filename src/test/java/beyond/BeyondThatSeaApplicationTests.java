package beyond;

import javax.sql.DataSource;

import jakarta.persistence.EntityManagerFactory;
import org.junit.jupiter.api.Test;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.context.ApplicationContext;

import static org.assertj.core.api.Assertions.assertThat;

@SpringBootTest
class BeyondThatSeaApplicationTests {

	@Test
	void startsWithoutDatabaseOrJpa(ApplicationContext context) {
		assertThat(context.getBeansOfType(DataSource.class)).isEmpty();
		assertThat(context.getBeansOfType(EntityManagerFactory.class)).isEmpty();
	}

}
