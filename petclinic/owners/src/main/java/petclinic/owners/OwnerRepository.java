package petclinic.owners;

import org.springframework.data.domain.Page;
import org.springframework.data.domain.Pageable;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;
import org.springframework.data.jpa.repository.JpaRepository;

public interface OwnerRepository extends JpaRepository<Owner, Integer> {
    @Query("select distinct o from Owner o left join o.pets where o.lastName like :lastName%")
    Page<Owner> findByLastName(@Param("lastName") String lastName, Pageable pageable);
}
