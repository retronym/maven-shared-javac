package petclinic.vets;

import jakarta.persistence.Entity;
import jakarta.persistence.Table;
import petclinic.model.NamedEntity;

@Entity
@Table(name = "specialties")
public class Specialty extends NamedEntity {}
