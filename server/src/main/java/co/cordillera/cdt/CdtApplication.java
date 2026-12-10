package co.cordillera.cdt;

import org.springframework.boot.SpringApplication;
import org.springframework.boot.autoconfigure.SpringBootApplication;
import org.springframework.context.annotation.Bean;
import org.springframework.r2dbc.core.DatabaseClient;
import org.springframework.transaction.reactive.TransactionalOperator;
import java.time.Clock;

@SpringBootApplication
public class CdtApplication {
  public static void main(String[] args) { SpringApplication.run(CdtApplication.class, args); }
  @Bean CdtService cdtService(DatabaseClient db, TransactionalOperator tx) { return new CdtService(db, tx, Clock.systemUTC()); }
}
