package minibank.account;

import java.util.Optional;

/** Storage for accounts. In a real bank this would be a database. */
public interface AccountRepository {

    Optional<Account> findById(String id);

    void save(Account account);
}
