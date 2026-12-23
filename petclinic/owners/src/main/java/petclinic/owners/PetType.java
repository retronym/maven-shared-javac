package petclinic.owners;

import jakarta.persistence.Entity;
import jakarta.persistence.Table;
import petclinic.model.NamedEntity;

@Entity
@Table(name = "types")
public class PetType extends NamedEntity {}
