package beyond.persistence;

import java.util.Arrays;
import java.util.List;

import jakarta.persistence.Column;
import jakarta.persistence.EntityManagerFactory;
import jakarta.persistence.Table;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.condition.EnabledIfEnvironmentVariable;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.context.ActiveProfiles;

import static org.assertj.core.api.Assertions.assertThat;

@SpringBootTest
@ActiveProfiles("db")
@EnabledIfEnvironmentVariable(named = "BTS_TEST_ISOLATED_DB", matches = "true")
class JpaMappingTests {

	@Test
	void mapsEveryBusinessColumnAfterFlywayMigration(@Autowired EntityManagerFactory factory,
			@Autowired JdbcTemplate jdbc) {
		// 최초 기동 시에는 앱 계정에 업무 테이블 조회 권한을 부여하기 전이다.
		List<String> columns = jdbc.queryForList("""
				SELECT c.relname || '.' || a.attname
				FROM pg_catalog.pg_class c
				JOIN pg_catalog.pg_attribute a ON a.attrelid = c.oid
				WHERE c.relnamespace = 'beyond'::regnamespace AND c.relkind = 'r'
				  AND c.relname <> 'flyway_schema_history' AND a.attnum > 0 AND NOT a.attisdropped
				""", String.class);

		var entities = factory.getMetamodel().getEntities();
		var mapped = entities.stream().flatMap(entity -> {
			Class<?> type = entity.getJavaType();
			Table table = type.getAnnotation(Table.class);
			assertThat(table.schema()).isEqualTo("beyond");
			return Arrays.stream(type.getDeclaredFields())
				.filter(field -> field.isAnnotationPresent(Column.class))
				.map(field -> table.name() + "." + field.getAnnotation(Column.class).name());
		}).toList();

		assertThat(entities).hasSize(6);
		assertThat(mapped).hasSize(58).containsExactlyInAnyOrderElementsOf(columns);
	}

}
