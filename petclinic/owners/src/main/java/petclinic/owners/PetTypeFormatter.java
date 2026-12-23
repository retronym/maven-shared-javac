package petclinic.owners;

import java.text.ParseException;
import java.util.Locale;
import org.springframework.format.Formatter;
import org.springframework.stereotype.Component;

@Component
public class PetTypeFormatter implements Formatter<PetType> {
    @Override
    public String print(PetType type, Locale locale) { return type.getName(); }

    @Override
    public PetType parse(String text, Locale locale) throws ParseException {
        if (text.isBlank()) throw new ParseException("no pet type", 0);
        PetType type = new PetType();
        type.setName(text);
        return type;
    }
}
