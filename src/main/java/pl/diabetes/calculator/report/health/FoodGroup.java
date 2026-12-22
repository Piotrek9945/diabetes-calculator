package pl.diabetes.calculator.report.health;

import java.util.List;

/**
 * Food groups for the diet pattern ({@link FoodPatternAnalyzer}). The food DB has only macronutrients, so likely
 * micronutrient gaps come from how often a group is eaten; {@link #supplies} tells the agent what a group provides.
 * <p>
 * {@link #keywords} are word prefixes of the normalized name (lower case, no Polish diacritics, see
 * {@link pl.diabetes.calculator.report.data.FoodPortion#key}); a keyword with a space is a phrase. {@link #excluded}
 * prefixes or phrases stop the group from matching (e.g. "serce" is not cheese).
 */
public enum FoodGroup {
    FISH("ryby i owoce morza", "omega-3 (EPA, DHA), witamina D, jod, selen, białko",
         List.of("ryb", "losos", "sledz", "sledzi", "makrel", "tunczyk", "sardyn", "dorsz", "pstrag", "mintaj",
                 "szprot", "krewet", "halibut", "tilapi", "morszczuk", "flader", "panga", "paluszki rybne", "sushi",
                 "owoce morza", "kalmar", "malz"),
         List.of()),
    DAIRY("nabiał", "wapń, witamina B12, jod, białko",
          List.of("mleko", "mlek", "mleczn", "jogurt", "kefir", "maslank", "ser ", "sera", "serek", "serem", "sery",
                  "twarog", "skyr", "mozzarell", "parmezan", "feta", "fety", "gouda", "edamsk", "ricott", "mascarpon",
                  "smietan", "zsiadl", "cappuccino", "latte"),
          List.of("mleko kokos", "mleko owsian", "mleko migdal", "mleko sojow", "mleko ryzow", "napoj roslin",
                  "maslo orzechowe")),
    EGGS("jajka", "witamina B12, witamina D, cholina, białko",
         List.of("jaj", "omlet", "jajecznic", "szakszuk"),
         List.of()),
    POULTRY("drób", "białko, niacyna, witamina B6",
            List.of("kurczak", "kurczc", "kurzy", "kurze", "indyk", "indycz", "drob", "kaczk", "kacz"),
            List.of()),
    RED_MEAT("czerwone mięso", "żelazo hemowe, cynk, witamina B12",
             List.of("wolow", "wolowin", "wieprz", "schab", "karkowk", "cielec", "cielecin", "jagniec", "mielon",
                     "kotlet", "gulasz", "stek", "burger", "hamburger", "zeberk", "poledwic wol", "golonk",
                     "kebab", "gyros", "szaszlyk"),
             List.of("kotlet sojow", "burger wege", "burger roslin", "kotlet z ciecierzycy", "kotlet z kurczak",
                     "kotlet drobiow", "kotlet z indyk", "burger z kurczak")),
    PROCESSED_MEAT("wędliny i przetworzone mięso", "sól, tłuszcze nasycone (ograniczać)",
                   List.of("kielbas", "parowk", "szynk", "salami", "kabanos", "pasztet", "boczek", "bekon",
                           "mortadel", "wedlin", "parowek", "frankfurter", "poledwic", "kaszank",
                           "pepperoni", "chorizo"),
                   List.of("poledwic wol")),
    OFFAL("podroby", "żelazo, witamina A, witamina B12, folian",
          List.of("watrob", "podrob", "zoladk", "serca", "serce", "serduszk", "nerki", "ozor"),
          List.of()),
    LEGUMES("strączki i soja", "błonnik, folian, magnez, potas, żelazo niehemowe, białko",
            List.of("fasol", "ciecierzyc", "soczewic", "groch", "hummus", "tofu", "soj", "edamame", "bob ", "bobu", "falafel",
                    "tempeh"),
            List.of("fasolka szparagowa", "fasolki szparagowej", "groszek ptysiowy", "sos sojowy")),
    NUTS_SEEDS("orzechy i nasiona", "magnez, witamina E, cynk, zdrowe tłuszcze",
               List.of("orzech", "migdal", "nerkowc", "pestk", "slonecznik", "siemie", "lnian", "chia", "sezam",
                       "pistacj", "maslo orzechowe", "laskow", "wloskie", "pekan", "makadami", "tahini", "mak "),
               List.of()),
    WHOLE_GRAINS("pełne ziarna", "błonnik, magnez, witaminy B, żelazo",
                 List.of("pelnoziarn", "razow", "graham", "owsian", "platki owsiane", "owsianka", "gryczan",
                         "peczak", "jeczmien", "jeczmienn", "ryz brazowy", "ryz dziki", "otreb", "zytni", "musli",
                         "granol", "kasza", "komosa", "quinoa", "orkisz", "bulgur", "wasa", "pumpernikiel"),
                 List.of("kasza manna", "kaszy mannej", "manna", "mleko owsian", "napoj owsian")),
    REFINED_GRAINS("produkty z białej mąki", "głównie energia",
                   List.of("bulk", "bagiet", "chleb pszenny", "pszenn", "tost", "ryz bialy", "ryz ", "ryzu",
                           "makaron", "spaghett", "penne", "pizz", "nalesnik", "pierog", "kluski", "kopytk",
                           "kajzer", "croissant", "rogal", "chleb", "kanapk", "wrap", "tortill", "kasza manna",
                           "manna", "kuskus", "placki", "gofr", "pancake", "pita", "cebularz", "obwarzan",
                           "precel"),
                   List.of("pelnoziarn", "razow", "ryz brazowy", "ryz dziki", "graham", "chleb zytni")),
    VEGETABLES("warzywa", "błonnik, folian, potas, witamina C, witamina K",
               List.of("warzyw", "salat", "pomidor", "ogor", "papryk", "marchew", "marchw", "brokul", "kapust",
                       "cukini", "kalafior", "burak", "buracz", "rzodkiew", "cebul", "fasolka szparagowa",
                       "fasolki szparagowej", "szpinak", "jarmuz", "rukol", "por ", "pora", "seler", "dyni", "dynia",
                       "baklazan", "szparag", "kalarep", "pietruszk", "natk", "czosn", "grzyb", "pieczark", "kukurydz",
                       "groszek", "brukselk", "surowk", "mizeri", "leczo", "ratatouille", "awokado", "oliwk",
                       "zupa pomidor", "barszcz", "ogorkow", "kiszon", "pak choi", "roszponk"),
               List.of("cebularz", "salatka z ziemniak", "salatka jarzynowa")),
    LEAFY_GREENS("warzywa liściaste", "folian, magnez, potas, witamina K",
                 List.of("szpinak", "jarmuz", "rukol", "salata", "salaty", "salate", "salat ", "natk", "roszponk",
                         "bocwin", "botwin", "pak choi"),
                 List.of()),
    POTATOES("ziemniaki", "potas, witamina C, energia",
             List.of("ziemniak", "ziemniacz", "frytk", "puree", "pyry", "placki ziemniaczane", "batat"),
             List.of()),
    FRUIT("owoce", "witamina C, potas, błonnik, polifenole",
          List.of("jablk", "jablek", "banan", "grusz", "truskaw", "borowk", "jagod", "malin", "pomarancz",
                  "mandaryn", "kiwi", "winogr", "sliwk", "owoc", "brzoskw", "nektaryn", "morel", "arbuz", "melon",
                  "ananas", "mango", "czeresn", "wisni", "porzeczk", "grejpfrut", "cytryn", "rodzynk", "daktyl",
                  "figi", "zurawin", "agrest"),
          List.of("owoce morza", "sok", "nektar", "dzem", "jogurt owocowy")),
    SWEETS("słodycze i desery", "cukier, tłuszcz (ograniczać)",
           List.of("czekolad", "ciast", "ciastk", "baton", "lody", "loda", "drozdzowk", "paczek", "paczk", "dzem",
                   "miod", "cukier", "deser", "cukierk", "zelk", "wafel", "wafl", "sernik", "szarlotk", "tort",
                   "budyn", "kisiel", "nutell", "rogalik", "muffin", "babeczk", "chalw", "biszkopt", "piernik",
                   "herbatnik", "keks", "pryncypalk", "snickers", "twix", "prince polo", "princessa", "kinder",
                   "michalk", "krowk", "praling", "batonik", "rafaello", "merci"),
           List.of("czekolada gorzka 90")),
    SUGARY_DRINKS("słodkie napoje i soki", "cukier (ograniczać)",
                  List.of("sok", "cola", "coca", "pepsi", "napoj", "nektar", "lemoniad", "fanta", "sprite",
                          "oranzad", "energetyk", "red bull", "kompot", "syrop"),
                  List.of("napoj roslin"));

    private final String label;
    private final String supplies;
    private final List<String> keywords;
    private final List<String> excluded;

    FoodGroup(String label, String supplies, List<String> keywords, List<String> excluded) {
        this.label = label;
        this.supplies = supplies;
        this.keywords = keywords;
        this.excluded = excluded;
    }

    public String label() {
        return label;
    }

    public String supplies() {
        return supplies;
    }

    List<String> keywords() {
        return keywords;
    }

    List<String> excluded() {
        return excluded;
    }
}
