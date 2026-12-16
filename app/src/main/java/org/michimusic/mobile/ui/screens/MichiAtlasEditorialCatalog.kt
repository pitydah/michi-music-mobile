package org.michimusic.mobile.ui.screens

import java.util.Collections

/**
 * K02 OFFLINE editorial sample. All descriptions are original Spanish paraphrases;
 * references are source provenance, NOT content copied under an assumed license.
 *
 * Exact UI7 canonical keys only. No fuzzy search, artist inference, web calls,
 * database writes, or automatic upstream MusicBrainz identities.
 */
internal data class AtlasMilestone(
    val period: String,
    val title: String,
    val description: String,
    val source: AtlasSource,
)

internal data class AtlasMusicScene(
    val place: String,
    val period: String,
    val context: String,
    val source: AtlasSource,
)

internal data class AtlasEditorialPage(
    val genreId: String,
    val displayName: String,
    val overview: String,
    val overviewSource: AtlasSource,
    val milestones: List<AtlasMilestone>,
    val scenes: List<AtlasMusicScene>,
    val relations: List<AtlasVerifiedRelation>,
)

/** Bounded, constant-size, lazy registry loaded only when a genre Atlas opens. */
internal object MichiAtlasEditorialCatalog {
    private val pop1984 = AtlasSource(
        "Rock & Roll Hall of Fame — 1984", "https://rockhall.com/exhibitions/1984/",
    )
    private val duran = AtlasSource(
        "Rock & Roll Hall of Fame — Duran Duran", "https://rockhall.com/inductees/duran-duran/",
    )
    private val newOrder = AtlasSource(
        "Rock & Roll Hall of Fame — Joy Division / New Order",
        "https://rockhall.com/es/inductees/joy-division-new-order/",
    )
    private val wuerzburg = AtlasSource(
        "Universidad de Würzburg — Krautrock",
        "https://www.uni-wuerzburg.de/en/news-and-events/einblick/single/news/krautrock/",
    )
    private val michigan = AtlasSource(
        "University of Michigan Press — Krautrock: German Music in the Seventies",
        "https://press.umich.edu/Books/K/Krautrock2",
    )
    private val abc = AtlasSource(
        "ABC Double J — Guía de hip-hop de los noventa: trip-hop",
        "https://www.abc.net.au/listen/doublej/music-reads/features/beginners-guide-to-90s-hip-hop-j-files-feature/102674300",
    )
    private val cambridge = AtlasSource(
        "Cambridge University Press — Just Don't Call it Trip Hop",
        "https://www.cambridge.org/core/journals/organised-sound/article/abs/just-dont-call-it-trip-hop-reconciling-the-bristol-sound-style-with-the-trip-hop-genre/B4944FEFB7C30977DA7CF0CB3AC07465",
    )

    private val zdfNdw = AtlasSource(
        "ZDFinfo — Neue Deutsche Welle",
        "https://presseportal.zdf.de/pressemappe/neue-deutsche-welle",
    )
    private val sageDark = AtlasSource(
        "SAGE Encyclopedia of Music and Culture — Darkwave",
        "https://doi.org/10.4135/9781483317731.n218",
    )
    private val ebscoArt = AtlasSource(
        "EBSCO Research — Art Rock",
        "https://www.ebsco.com/research-starters/music/art-rock",
    )
    private val folkwaysSon = AtlasSource(
        "Smithsonian Folkways — Sextetos Cubanos: Sones 1930",
        "https://folkways.si.edu/sextetos-cubanos/world/music/album/smithsonian",
    )
    private val folkwaysSalsa = AtlasSource(
        "Smithsonian Folkways — Folk Music of Cuba",
        "https://folkways.si.edu/folk-music-of-cuba/world/music/album/smithsonian",
    )

    // K13: primary institutional / scholarly references, reviewed editorially.
    private val rockhallPunk = AtlasSource(
        "Rock & Roll Hall of Fame — Punk at 50",
        "https://rockhall.com/hey-ho-lets-go/",
    )
    private val rockhallHerc = AtlasSource(
        "Rock & Roll Hall of Fame — DJ Kool Herc",
        "https://rockhall.com/inductees/dj-kool-herc/",
    )
    private val detroitAtkins = AtlasSource(
        "Detroit Historical Society — Juan Atkins",
        "https://www.detroithistorical.org/learn/online-research/encyclopedia-of-detroit/atkins-juan",
    )
    private val detroitMojo = AtlasSource(
        "Detroit Historical Society — The Electrifying Mojo",
        "https://www.detroithistorical.org/learn/online-research/encyclopedia-of-detroit/electrifying-mojo",
    )
    private val oxfordSalsa = AtlasSource(
        "Oxford Bibliographies in Music — Salsa (Sean Bellaviti, 2020)",
        "https://academic.oup.com/reference/62400/reference-article-abstract/555391545",
    )
    private val rockhallProg = AtlasSource(
        "Rock & Roll Hall of Fame Library — Progressive Rock",
        "https://library.rockhall.com/progressive_rock",
    )


    // K14: independent institutional records. URLs are source metadata only;
    // Atlas never fetches them in the background or reproduces copyrighted media.
    private val unescoTango = AtlasSource(
        "UNESCO — El tango, patrimonio cultural inmaterial (2009)",
        "https://ich.unesco.org/es/RL/el-tango-00258",
    )
    private val unescoReggae = AtlasSource(
        "UNESCO — El reggae de Jamaica, patrimonio cultural inmaterial (2018)",
        "https://ich.unesco.org/es/RL/el-reggae-de-jamaica-01398",
    )
    private val folkwaysCumbia = AtlasSource(
        "Smithsonian Folkways — Los Gaiteros de San Jacinto: Un Fuego de Sangre Pura",
        "https://folkways.si.edu/los-gaiteros-de-san-jacinto/un-fuego-de-sangre-pura-from-colombia/latin-world/music/album/smithsonian",
    )
    private val folkwaysCumbiaPeru = AtlasSource(
        "Smithsonian Folkways — A Field Guide to Peru: cumbia y chicha",
        "https://folkways.si.edu/playlist/a-field-guide-to-peru",
    )
    private val smithsonianBossa = AtlasSource(
        "Smithsonian Magazine — João Gilberto y el desarrollo de la bossa nova",
        "https://www.smithsonianmag.com/smart-news/remembering-bossa-nova-pioneer-joao-gilberto-180972578/",
    )
    private val libraryCongressBossa = AtlasSource(
        "Library of Congress — The Blog from Ipanema",
        "https://blogs.loc.gov/nls-music-notes/2019/11/the-blog-from-ipanema/",
    )
    private val rockhallFela = AtlasSource(
        "Rock & Roll Hall of Fame — Fela Kuti y los orígenes del afrobeat",
        "https://rockhall.com/inductees/fela-kuti/",
    )

    private val pages: Map<String, AtlasEditorialPage> by lazy(LazyThreadSafetyMode.PUBLICATION) {
        listOf(
            AtlasEditorialPage(
                genreId = "pop",
                displayName = "Pop",
                overview = "Pop es un campo amplio y cambiante: sus expresiones atraviesan géneros y formatos, " +
                    "por lo que no tiene una única genealogía. En los años ochenta, el videoclip ayudó " +
                    "a transformar su circulación internacional.",
                overviewSource = pop1984,
                milestones = listOf(AtlasMilestone(
                    "1984", "La expansión del videoclip",
                    "La programación musical televisiva contribuyó a difundir artistas pop y propuestas new wave.", pop1984,
                )),
                scenes = emptyList(),
                relations = emptyList(), // Deliberately NO fabricated universal Pop roots.
            ),
            AtlasEditorialPage(
                genreId = "new wave",
                displayName = "New Wave",
                overview = "New Wave identifica varias propuestas de fines de los setenta y los ochenta. " +
                    "Agrupó artistas que mezclaron canciones pop con recursos electrónicos y una nueva cultura visual.",
                overviewSource = duran,
                milestones = listOf(AtlasMilestone(
                    "Década de 1980", "New Wave y cultura del videoclip",
                    "Duran Duran destacó por un lenguaje audiovisual que acompañó su difusión internacional.", duran,
                )),
                scenes = listOf(AtlasMusicScene(
                    "Reino Unido", "Años ochenta",
                    "Duran Duran se desarrolló dentro del entorno británico asociado a New Wave.", duran,
                )),
                relations = listOf(
                    AtlasVerifiedRelation(
                        fromGenreId = "new wave", toGenreId = "synth-pop",
                        kind = AtlasRelationKind.ASSOCIATED_WITH, sources = listOf(duran),
                        targetDisplayName = "Synth-Pop",
                        explanation = "Ambas denominaciones convivieron en bandas que combinaron canción pop " +
                            "y sintetizadores; esto no afirma que sean géneros idénticos.",
                    ),
                    AtlasVerifiedRelation(
                        fromGenreId = "new wave", toGenreId = "darkwave",
                        kind = AtlasRelationKind.ASSOCIATED_WITH, sources = listOf(sageDark),
                        targetDisplayName = "Dark Wave",
                        explanation = "La bibliografía describe Dark Wave como una corriente de post-punk " +
                            "que combinó recursos de New Wave con una estética más introspectiva.",
                    ),
                ),
            ),
            AtlasEditorialPage(
                genreId = "synth-pop",
                displayName = "Synth-Pop",
                overview = "Synth-Pop sitúa los sintetizadores y la producción electrónica en el centro " +
                    "de propuestas de canción pop. New Order es una referencia relevante de su expansión en los ochenta.",
                overviewSource = newOrder,
                milestones = listOf(AtlasMilestone(
                    "Década de 1980", "New Order y el lenguaje electrónico",
                    "Después de Joy Division, New Order incorporó sintetizadores y ritmos orientados al baile.", newOrder,
                )),
                scenes = listOf(AtlasMusicScene(
                    "Manchester, Reino Unido", "Años ochenta",
                    "La trayectoria de New Order conectó post-punk, electrónica y cultura de clubes.", newOrder,
                )),
                relations = listOf(AtlasVerifiedRelation(
                    fromGenreId = "synth-pop", toGenreId = "new wave",
                    kind = AtlasRelationKind.ASSOCIATED_WITH, sources = listOf(duran),
                    targetDisplayName = "New Wave",
                    explanation = "Algunas bandas new wave incorporaron sintetizadores; las etiquetas " +
                        "pueden cruzarse sin establecer una relación de ascendencia universal.",
                )),
            ),
            AtlasEditorialPage(
                genreId = "krautrock",
                displayName = "Krautrock",
                overview = "Krautrock reúne escenas experimentales de Alemania Occidental desde fines de " +
                    "los años sesenta. Es una denominación amplia y discutida, no un único sonido homogéneo.",
                overviewSource = wuerzburg,
                milestones = listOf(AtlasMilestone(
                    "1967–1979", "Experimentación en Alemania Occidental",
                    "El término agrupa prácticas psicodélicas, electrónicas y de rock experimental.", wuerzburg,
                )),
                scenes = listOf(AtlasMusicScene(
                    "Alemania Occidental", "Finales de 1960–década de 1970",
                    "La escena incluyó proyectos experimentales como Can, Faust y Kraftwerk.", michigan,
                )),
                relations = listOf(AtlasVerifiedRelation(
                    fromGenreId = "krautrock", toGenreId = "techno",
                    kind = AtlasRelationKind.INFLUENCES, sources = listOf(michigan),
                    targetDisplayName = "Techno",
                    explanation = "La investigación histórica identifica influencia de estos experimentos " +
                        "alemanes en corrientes electrónicas posteriores, incluido el techno.",
                )),
            ),
            AtlasEditorialPage(
                genreId = "trip-hop",
                displayName = "Trip-Hop",
                overview = "Trip-Hop se asocia a una estética de producción lenta, samples y ritmos " +
                    "emparentados con el hip-hop. Su etiqueta se consolidó alrededor de la escena " +
                    "de Bristol durante los noventa, aunque parte de los músicos la cuestionó.",
                overviewSource = cambridge,
                milestones = listOf(
                    AtlasMilestone(
                        "1991", "Blue Lines, de Massive Attack",
                        "El álbum se convirtió en una referencia temprana de la escena asociada a Bristol.", abc,
                    ),
                    AtlasMilestone(
                        "1994", "Difusión del término Trip-Hop",
                        "La crítica musical británica empezó a popularizar esta denominación.", abc,
                    ),
                ),
                scenes = listOf(AtlasMusicScene(
                    "Bristol, Reino Unido", "Década de 1990",
                    "Escena vinculada a Massive Attack, Portishead y Tricky.", abc,
                )),
                relations = listOf(AtlasVerifiedRelation(
                    fromGenreId = "trip-hop", toGenreId = "hip-hop",
                    kind = AtlasRelationKind.INFLUENCED_BY, sources = listOf(abc),
                    targetDisplayName = "Hip-Hop",
                    explanation = "El trip-hop tomó recursos de producción, sampling y ritmos del hip-hop; " +
                        "no equivale a afirmar que todos sus artistas tengan el mismo origen.",
                )),
            ),
            AtlasEditorialPage(
                genreId = "ndw", displayName = "NDW",
                overview = "Neue Deutsche Welle fue una escena de música popular alemana de fines " +
                    "de los setenta y comienzos de los ochenta. Reunió propuestas de origen punk " +
                    "y expresiones comerciales posteriores; no constituyó un único estilo homogéneo.",
                overviewSource = zdfNdw,
                milestones = listOf(
                    AtlasMilestone("Finales de 1970", "Escena inicial",
                        "En Düsseldorf y otras ciudades surgieron grupos de espíritu punk, crítico " +
                            "y experimental, anteriores a la expansión comercial.", zdfNdw),
                    AtlasMilestone("Comienzos de 1980", "Difusión masiva",
                        "El movimiento alcanzó nuevos públicos; la propia etiqueta NDW agrupó " +
                            "artistas muy distintos.", zdfNdw),
                ),
                scenes = listOf(AtlasMusicScene(
                    "Düsseldorf y otras ciudades alemanas", "Finales de 1970–años ochenta",
                    "La serie documental de ZDF distingue pioneros y fases comerciales posteriores.", zdfNdw,
                )),
                relations = listOf(AtlasVerifiedRelation(
                    fromGenreId = "ndw", toGenreId = "punk",
                    kind = AtlasRelationKind.INFLUENCED_BY, sources = listOf(zdfNdw),
                    targetDisplayName = "Punk",
                    explanation = "ZDF documenta la influencia del punk en la primera etapa de NDW; " +
                        "no todos los artistas posteriores compartieron la misma trayectoria.",
                )),
            ),
            AtlasEditorialPage(
                genreId = "darkwave", displayName = "Dark Wave",
                overview = "Dark Wave se desarrolló desde el post-punk a finales de los años setenta " +
                    "y principios de los ochenta. No fue un género único en todos los países; " +
                    "algunas variantes combinaron New Wave con temáticas introspectivas.",
                overviewSource = sageDark,
                milestones = listOf(AtlasMilestone(
                    "Finales de 1970–inicios de 1980", "Primeras escenas post-punk",
                    "Los usos tempranos de la denominación se vincularon a transformaciones " +
                        "del post-punk y New Wave; la terminología evolucionó después.", sageDark,
                )),
                scenes = emptyList(),
                relations = listOf(AtlasVerifiedRelation(
                    fromGenreId = "darkwave", toGenreId = "new wave",
                    kind = AtlasRelationKind.ASSOCIATED_WITH, sources = listOf(sageDark),
                    targetDisplayName = "New Wave",
                    explanation = "La referencia académica sitúa recursos New Wave entre las influencias " +
                        "estéticas de parte de Dark Wave, sin equiparar las dos etiquetas.",
                )),
            ),
            AtlasEditorialPage(
                genreId = "art rock", displayName = "Art Rock",
                overview = "Art Rock reúne prácticas de rock que incorporaron recursos de la " +
                    "vanguardia y de la música académica. Su frontera con el rock progresivo " +
                    "es discutida y depende de la clasificación utilizada.",
                overviewSource = ebscoArt,
                milestones = listOf(AtlasMilestone(
                    "Finales de 1960–década de 1970", "Expansión de propuestas artísticas",
                    "Músicos del rock incorporaron técnicas de composición y formatos " +
                        "experimentales que trascendían la estructura convencional de canción.", ebscoArt,
                )),
                scenes = emptyList(),
                relations = listOf(AtlasVerifiedRelation(
                    fromGenreId = "art rock", toGenreId = "progressive rock",
                    kind = AtlasRelationKind.ASSOCIATED_WITH, sources = listOf(ebscoArt),
                    targetDisplayName = "Rock progresivo",
                    explanation = "Las fuentes emplean en ocasiones Art Rock y Progressive Rock como " +
                        "términos superpuestos; no se presenta una genealogía universal.",
                )),
            ),
            AtlasEditorialPage(
                genreId = "son cubano", displayName = "Son Cubano",
                overview = "El son cubano surgió en el este de Cuba durante el siglo XIX, " +
                    "combinando tradiciones musicales diversas. Su instrumentación y los " +
                    "formatos de agrupación cambiaron a medida que se extendió hacia La Habana.",
                overviewSource = folkwaysSon,
                milestones = listOf(AtlasMilestone(
                    "Finales del siglo XIX–década de 1930", "Del oriente cubano al sexteto",
                    "Desde el ámbito oriental, el son se difundió y en los años veinte " +
                        "se consolidaron formaciones como el sexteto.", folkwaysSon,
                )),
                scenes = listOf(AtlasMusicScene(
                    "Oriente, Cuba", "Finales del siglo XIX",
                    "Smithsonian Folkways sitúa allí el desarrollo temprano del son.", folkwaysSon,
                )),
                relations = listOf(AtlasVerifiedRelation(
                    fromGenreId = "son cubano", toGenreId = "salsa",
                    kind = AtlasRelationKind.INFLUENCES, sources = listOf(folkwaysSalsa),
                    targetDisplayName = "Salsa",
                    explanation = "La tradición del son aportó recursos musicales a la salsa; " +
                        "la salsa también incorpora otras tradiciones caribeñas.",
                )),
            ),
            // K13: five already-referenced destinations become source-backed pages.
            // Exact relation targets are reused; no new taxonomy/parser is introduced.
            AtlasEditorialPage(
                genreId = "punk", displayName = "Punk",
                overview = "El punk reunió diversas escenas musicales y culturales a mediados de los " +
                    "setenta, con focos destacados en Nueva York y Londres. Sus propuestas " +
                    "cuestionaron convenciones del rock y favorecieron prácticas independientes; " +
                    "no todas las bandas compartieron un programa ni un sonido idéntico.",
                overviewSource = rockhallPunk,
                milestones = listOf(AtlasMilestone(
                    "Mediados de la década de 1970", "Escenas tempranas del punk",
                    "Bandas y públicos de Nueva York y Londres desarrollaron estilos y " +
                        "espacios propios; su historia incluye música, diseño y cultura DIY.", rockhallPunk,
                )),
                scenes = listOf(
                    AtlasMusicScene("Nueva York, Estados Unidos", "Mediados de los años setenta",
                        "Espacios independientes y artistas como Ramones y Patti Smith formaron " +
                            "parte de una escena heterogénea.", rockhallPunk),
                    AtlasMusicScene("Londres, Reino Unido", "Mediados de los años setenta",
                        "Otra escena decisiva reunió proyectos como The Clash y Sex Pistols.", rockhallPunk),
                ),
                relations = listOf(
                    AtlasVerifiedRelation(
                        fromGenreId = "punk", toGenreId = "ndw",
                        kind = AtlasRelationKind.INFLUENCES, sources = listOf(zdfNdw),
                        targetDisplayName = "NDW",
                        explanation = "La fase inicial de Neue Deutsche Welle recibió influencias " +
                            "del punk; esto no caracteriza por igual a toda la NDW posterior.",
                    ),
                    AtlasVerifiedRelation(
                        fromGenreId = "punk", toGenreId = "new wave",
                        kind = AtlasRelationKind.ASSOCIATED_WITH, sources = listOf(rockhallPunk),
                        targetDisplayName = "New Wave",
                        explanation = "Las escenas y denominaciones se entrecruzaron en algunos " +
                            "artistas y públicos; la asociación no fija una descendencia única.",
                    ),
                ),
            ),
            AtlasEditorialPage(
                genreId = "hip-hop", displayName = "Hip-Hop",
                overview = "La cultura hip-hop se desarrolló en comunidades del Bronx durante los " +
                    "años setenta. Las fiestas de barrio y la selección de breaks por DJs " +
                    "aportaron prácticas musicales que luego evolucionaron en múltiples direcciones.",
                overviewSource = rockhallHerc,
                milestones = listOf(AtlasMilestone(
                    "1973", "Fiesta del Bronx y cultura del break",
                    "La historia de DJ Kool Herc sitúa en una fiesta del Bronx un hito " +
                        "representativo de las técnicas de repetición de breaks.", rockhallHerc,
                )),
                scenes = listOf(AtlasMusicScene(
                    "Bronx, Nueva York", "Década de 1970",
                    "La cultura de las fiestas de barrio hizo de los DJs y los ritmos " +
                        "de baile elementos centrales de esta escena.", rockhallHerc,
                )),
                relations = listOf(AtlasVerifiedRelation(
                    fromGenreId = "hip-hop", toGenreId = "trip-hop",
                    kind = AtlasRelationKind.INFLUENCES, sources = listOf(cambridge),
                    targetDisplayName = "Trip-Hop",
                    explanation = "El trip-hop incorporó técnicas de sampling y ritmos vinculados " +
                        "al hip-hop, además de otras influencias de la escena de Bristol.",
                )),
            ),
            AtlasEditorialPage(
                genreId = "techno", displayName = "Techno",
                overview = "El techno de Detroit se desarrolló desde experiencias de producción " +
                    "electrónica afroamericana durante los años ochenta. Juan Atkins, Derrick " +
                    "May y Kevin Saunderson figuran entre sus pioneros, dentro de una escena más amplia.",
                overviewSource = detroitAtkins,
                milestones = listOf(AtlasMilestone(
                    "Década de 1980", "Primeras producciones del techno de Detroit",
                    "Juan Atkins y otros productores combinaron sintetizadores, cajas de " +
                        "ritmos e influencias diversas en la escena de Detroit.", detroitAtkins,
                )),
                scenes = listOf(AtlasMusicScene(
                    "Detroit y Belleville, Michigan", "Década de 1980",
                    "Las trayectorias de Atkins, May y Saunderson se relacionaron con " +
                        "la difusión musical de radio y clubes locales.", detroitMojo,
                )),
                relations = listOf(AtlasVerifiedRelation(
                    fromGenreId = "techno", toGenreId = "krautrock",
                    kind = AtlasRelationKind.INFLUENCED_BY,
                    sources = listOf(detroitAtkins, wuerzburg),
                    targetDisplayName = "Krautrock",
                    explanation = "Kraftwerk fue una influencia documentada para Juan Atkins. " +
                        "Se trata de una vía histórica concreta desde la electrónica alemana, " +
                        "no de una afirmación sobre toda la música etiquetada Krautrock.",
                )),
            ),
            AtlasEditorialPage(
                genreId = "salsa", displayName = "Salsa",
                overview = "La salsa se consolidó como denominación de música bailable " +
                    "afrocaribeña en el entorno latino de Nueva York durante los años setenta. " +
                    "Sus vínculos con el son cubano son fundamentales, pero sus formas e " +
                    "identidades culturales exceden una sola tradición.",
                overviewSource = oxfordSalsa,
                milestones = listOf(AtlasMilestone(
                    "Década de 1970", "Consolidación de la denominación salsa",
                    "El uso comercial y cultural de la etiqueta se extendió en Nueva York " +
                        "sobre una escena musical de raíces caribeñas diversas.", oxfordSalsa,
                )),
                scenes = listOf(AtlasMusicScene(
                    "East Harlem / El Barrio, Nueva York", "Años setenta",
                    "La comunidad puertorriqueña y otros músicos latinoamericanos participaron " +
                        "en el desarrollo de la escena salsera neoyorquina.", oxfordSalsa,
                )),
                relations = listOf(AtlasVerifiedRelation(
                    fromGenreId = "salsa", toGenreId = "son cubano",
                    kind = AtlasRelationKind.INFLUENCED_BY, sources = listOf(oxfordSalsa),
                    targetDisplayName = "Son Cubano",
                    explanation = "El son cubano aportó recursos a la salsa, que también integró " +
                        "otras prácticas afrocaribeñas y una identidad urbana propia.",
                )),
            ),
            AtlasEditorialPage(
                genreId = "progressive rock", displayName = "Rock progresivo",
                overview = "El rock progresivo reunió numerosas propuestas de finales de los " +
                    "sesenta y los setenta, con exploraciones compositivas, instrumentales " +
                    "y narrativas muy distintas entre sí. King Crimson, Yes y Genesis " +
                    "desarrollaron caminos propios dentro de ese campo.",
                overviewSource = rockhallProg,
                milestones = listOf(AtlasMilestone(
                    "1968–1973", "Consolidación de propuestas progresivas",
                    "El panorama musical incluyó trabajos de King Crimson, Yes y otros " +
                        "grupos, con recursos del jazz, la música académica y la experimentación.", rockhallProg,
                )),
                scenes = emptyList(), // No geographic scene is asserted by this source.
                relations = listOf(AtlasVerifiedRelation(
                    fromGenreId = "progressive rock", toGenreId = "art rock",
                    kind = AtlasRelationKind.ASSOCIATED_WITH, sources = listOf(ebscoArt),
                    targetDisplayName = "Art Rock",
                    explanation = "Art Rock y Rock progresivo aparecen a veces como categorías " +
                        "solapadas, aunque su equivalencia depende de la clasificación usada.",
                )),
            ),

            // K14: five geographically diverse, independently sourced editorial pages.
            // Exact candidate canonical keys; Genre Fix resolution remains authoritative.
            AtlasEditorialPage(
                genreId = "tango", displayName = "Tango",
                overview = "El tango es una tradición musical, poética y de baile rioplatense " +
                    "con expresiones urbanas compartidas por Argentina y Uruguay. Su desarrollo " +
                    "incluyó comunidades populares, migraciones y múltiples intercambios " +
                    "culturales; no se atribuye a una sola ciudad ni a un inventor individual.",
                overviewSource = unescoTango,
                milestones = listOf(AtlasMilestone(
                    "2009", "Reconocimiento de UNESCO al tango rioplatense",
                    "Argentina y Uruguay presentaron conjuntamente la tradición del tango, " +
                        "inscrita en la Lista Representativa del Patrimonio Cultural Inmaterial.", unescoTango,
                )),
                scenes = listOf(
                    AtlasMusicScene("Buenos Aires, Argentina", "Tradición urbana rioplatense",
                        "La historia del tango incluye comunidades musicales y espacios " +
                            "de baile de Buenos Aires.", unescoTango),
                    AtlasMusicScene("Montevideo, Uruguay", "Tradición urbana rioplatense",
                        "Montevideo participa de la misma tradición transnacional, con " +
                            "trayectorias y prácticas propias.", unescoTango),
                ),
                relations = emptyList(), // No invented ancestry to an unrelated curated genre.
            ),
            AtlasEditorialPage(
                genreId = "reggae", displayName = "Reggae",
                overview = "El reggae de Jamaica tomó forma en espacios culturales del oeste de " +
                    "Kingston, articulando antecedentes musicales jamaicanos con elementos " +
                    "caribeños, afroamericanos y latinoamericanos. Ska y rocksteady forman " +
                    "parte de sus antecedentes, sin agotar la diversidad del género.",
                overviewSource = unescoReggae,
                milestones = listOf(
                    AtlasMilestone("Década de 1960", "Transformaciones musicales jamaicanas",
                        "La sucesión de experiencias musicales de ska y rocksteady fue parte " +
                            "del contexto de aparición del reggae.", unescoReggae),
                    AtlasMilestone("2018", "Patrimonio cultural inmaterial",
                        "UNESCO inscribió el reggae de Jamaica en su Lista Representativa.", unescoReggae),
                ),
                scenes = listOf(AtlasMusicScene(
                    "Oeste de Kingston, Jamaica", "Desarrollo histórico del reggae",
                    "UNESCO describe esta zona urbana y sus comunidades como un espacio " +
                        "cultural central para el desarrollo de la música reggae.", unescoReggae,
                )),
                relations = listOf(AtlasVerifiedRelation(
                    fromGenreId = "reggae", toGenreId = "ska",
                    kind = AtlasRelationKind.INFLUENCED_BY, sources = listOf(unescoReggae),
                    targetDisplayName = "Ska",
                    explanation = "El ska es un antecedente documentado dentro de una evolución " +
                        "en la que también intervino el rocksteady; no se afirma un " +
                        "paso directo y exclusivo desde ska al reggae.",
                )), // `ska` has no Atlas page yet: explanatory edge, not navigable page.
            ),
            AtlasEditorialPage(
                genreId = "cumbia", displayName = "Cumbia",
                overview = "La cumbia reúne tradiciones musicales y de baile del Caribe " +
                    "colombiano, con instrumentos y expresiones regionales diversas. " +
                    "Los Gaiteros de San Jacinto conservan repertorios donde conviven " +
                    "cumbia, gaita, puya y otros ritmos; no representan toda su historia.",
                overviewSource = folkwaysCumbia,
                milestones = listOf(AtlasMilestone(
                    "Finales de la década de 1950", "Circulación de la cumbia colombiana en Perú",
                    "Smithsonian Folkways documenta cómo grabaciones comerciales de " +
                        "cumbia colombiana influyeron en músicos peruanos y sus mezclas locales.",
                    folkwaysCumbiaPeru,
                )),
                scenes = listOf(AtlasMusicScene(
                    "San Jacinto, Caribe colombiano", "Tradición musical documentada",
                    "Los Gaiteros de San Jacinto muestran el uso de gaitas, tambores " +
                        "y maracas en repertorios de cumbia y otras danzas regionales.", folkwaysCumbia,
                )),
                relations = listOf(AtlasVerifiedRelation(
                    fromGenreId = "cumbia", toGenreId = "chicha",
                    kind = AtlasRelationKind.INFLUENCES, sources = listOf(folkwaysCumbiaPeru),
                    targetDisplayName = "Chicha peruana",
                    explanation = "En Perú, la cumbia colombiana participó en mezclas con " +
                        "tradiciones andinas y rock que contribuyeron a la chicha; " +
                        "no se reduce todo el género a una sola influencia.",
                )), // Destination editorial article to be curated in later cuts.
            ),
            AtlasEditorialPage(
                genreId = "bossa nova", displayName = "Bossa Nova",
                overview = "La bossa nova se desarrolló en Brasil a finales de los años cincuenta, " +
                    "con una manera renovada de interpretar ritmos de samba y recursos " +
                    "armónicos del jazz. João Gilberto y Antônio Carlos Jobim participaron " +
                    "de esa transformación, vinculada a la vida cultural de Río de Janeiro.",
                overviewSource = smithsonianBossa,
                milestones = listOf(
                    AtlasMilestone("1958", "Chega de Saudade y la nueva interpretación",
                        "El trabajo entre Gilberto y Jobim en torno a Chega de Saudade fue un " +
                            "hito en la difusión de las nuevas formas de acompañamiento vocal " +
                            "e instrumental.", smithsonianBossa),
                    AtlasMilestone("1962", "Jazz Samba y la circulación internacional",
                        "El cruce con músicos de jazz estadounidenses contribuyó a " +
                            "difundir la bossa nova fuera de Brasil.", libraryCongressBossa),
                ),
                scenes = listOf(AtlasMusicScene(
                    "Río de Janeiro, Brasil", "Finales de los años cincuenta",
                    "La colaboración de João Gilberto con Antônio Carlos Jobim se " +
                        "desarrolló dentro del ambiente musical carioca.", smithsonianBossa,
                )),
                relations = listOf(AtlasVerifiedRelation(
                    fromGenreId = "bossa nova", toGenreId = "samba",
                    kind = AtlasRelationKind.INFLUENCED_BY, sources = listOf(smithsonianBossa),
                    targetDisplayName = "Samba",
                    explanation = "La bossa nova reelaboró patrones de samba junto a otros " +
                        "recursos; es una relación musical documentada y no una equivalencia.",
                )), // No samba page yet; precise source remains visible.
            ),
            AtlasEditorialPage(
                genreId = "afrobeat", displayName = "Afrobeat",
                overview = "El afrobeat asociado a Fela Kuti surgió de intercambios entre " +
                    "música de África occidental, highlife, jazz, soul y funk. Su propuesta " +
                    "musical se vinculó con mensajes políticos y no debe confundirse con " +
                    "el uso contemporáneo del término Afrobeats.",
                overviewSource = rockhallFela,
                milestones = listOf(AtlasMilestone(
                    "Décadas de 1960 y 1970", "Consolidación de un lenguaje híbrido",
                    "Fela Kuti reunió prácticas de highlife y jazz con influencias del " +
                        "soul y el funk para desarrollar su lenguaje musical.", rockhallFela,
                )),
                scenes = listOf(AtlasMusicScene(
                    "Nigeria y circuitos musicales transatlánticos", "Años sesenta y setenta",
                    "La trayectoria de Kuti combinó su formación en Londres con " +
                        "tradiciones y debates culturales nigerianos.", rockhallFela,
                )),
                relations = listOf(AtlasVerifiedRelation(
                    fromGenreId = "afrobeat", toGenreId = "highlife",
                    kind = AtlasRelationKind.INFLUENCED_BY, sources = listOf(rockhallFela),
                    targetDisplayName = "Highlife",
                    explanation = "Fela Kuti incorporó elementos de highlife a su afrobeat " +
                        "junto al jazz, soul y funk; no se atribuye una genealogía " +
                        "exclusiva a la totalidad de ambos géneros.",
                )), // A future Atlas highlife article requires separate sourcing.
            ),
        ).map { page ->
            // Kotlin List is read-only by interface, not immutable at runtime.
            // Publish one frozen seed graph; no copies on every lookup.
            page.copy(
                milestones = Collections.unmodifiableList(ArrayList(page.milestones)),
                scenes = Collections.unmodifiableList(ArrayList(page.scenes)),
                relations = Collections.unmodifiableList(page.relations.map { relation ->
                    relation.copy(sources = Collections.unmodifiableList(ArrayList(relation.sources)))
                }),
            )
        }.associateBy(AtlasEditorialPage::genreId)
    }

    /** Exact canonical key. Never `contains`, fuzzy aliases, guesses, or title matching. */
    fun find(genreId: String): AtlasEditorialPage? = pages[genreId]?.takeIf(::atlasPageIsValid)

    /** For deterministic offline QA only; this is not library genre discovery. */
    fun curatedKeys(): Set<String> = Collections.unmodifiableSet(pages.keys)
}

/** Refuse any incomplete entry atomically: never publish a half-sourced historical page. */
internal fun atlasPageIsValid(page: AtlasEditorialPage): Boolean {
    if (!atlasCanonicalIdShape(page.genreId) || genreIsUnclassified(page.genreId) ||
        page.displayName.isBlank() || page.overview.isBlank() ||
        !atlasSourceIsSafe(page.overviewSource)) return false
    if (page.milestones.size > 16 || page.scenes.size > 12 || page.relations.size > 12) return false
    if (page.milestones.any { it.period.isBlank() || it.title.isBlank() || it.description.isBlank() || !atlasSourceIsSafe(it.source) }) return false
    if (page.scenes.any { it.place.isBlank() || it.period.isBlank() || it.context.isBlank() || !atlasSourceIsSafe(it.source) }) return false
    if (page.relations.any { it.targetDisplayName.isBlank() || it.explanation.isBlank() }) return false
    return atlasAcceptedRelations(page.genreId, page.relations).size == page.relations.size
}

internal fun atlasPageSources(page: AtlasEditorialPage): List<AtlasSource> =
    (listOf(page.overviewSource) + page.milestones.map { it.source } +
        page.scenes.map { it.source } + page.relations.flatMap { it.sources })
        .distinctBy(AtlasSource::url).take(16)
