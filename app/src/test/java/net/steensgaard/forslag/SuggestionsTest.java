package net.steensgaard.forslag;

import static org.junit.Assert.assertArrayEquals;
import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertNull;
import static org.junit.Assert.assertTrue;

import org.json.JSONArray;
import org.json.JSONObject;
import org.junit.Test;

import java.util.Arrays;
import java.util.Collections;
import java.util.List;

public class SuggestionsTest {

    @Test
    public void foldIgnoresCaseSpacesAndPunctuation() {
        assertEquals("tv2play", Suggestions.fold("TV 2 Play"));
        assertEquals("tv2play", Suggestions.fold("tv2-PLAY"));
        assertEquals("disneyplus", Suggestions.fold("Disney Plus"));
    }

    @Test
    public void parsesServiceLines() {
        Suggestions.Service s = Suggestions.parseService(" HBO Max , Max |com.wbd.stream");
        assertArrayEquals(new String[] {"HBO Max", "Max"}, s.names);
        assertEquals("com.wbd.stream", s.pkg);
        assertEquals("", Suggestions.parseService("Netflix").pkg);
        assertNull(Suggestions.parseService(" , |com.example"));
    }

    @Test
    public void matchesByFoldedNameOrIdAndSkipsLookalikes() throws Exception {
        JSONArray providers = new JSONArray("[{\"provider_id\":8,\"provider_name\":\"Netflix\"},"
                + "{\"provider_id\":1796,\"provider_name\":\"Netflix basic with Ads\"},"
                + "{\"provider_id\":383,\"provider_name\":\"TV2 Play\"},"
                + "{\"provider_id\":1899,\"provider_name\":\"Max\"},"
                + "{\"provider_id\":620,\"provider_name\":\"DR TV\"}]");
        Suggestions.Service netflix = Suggestions.parseService("Netflix|n");
        Suggestions.Service tv2 = Suggestions.parseService("TV 2 Play|t");
        Suggestions.Service max = Suggestions.parseService("HBO Max,Max|m");
        Suggestions.Service dr = Suggestions.parseService("620|d");
        Suggestions.Service none = Suggestions.parseService("YouSee Play|y");
        Suggestions.match(Arrays.asList(netflix, tv2, max, dr, none), providers);
        assertEquals(8, netflix.providerId);
        assertEquals(383, tv2.providerId);
        assertEquals("TV2 Play", tv2.label());
        assertEquals(1899, max.providerId);
        assertEquals(620, dr.providerId);
        assertEquals(-1, none.providerId);
        assertEquals("YouSee Play", none.label());
    }

    @Test
    public void parsesMoviesAndSeries() throws Exception {
        JSONObject movie = new JSONObject("{\"results\":[{\"id\":1,\"title\":\"Druk\",\"release_date\":\"2020-09-24\","
                + "\"overview\":\"Fire venner\",\"poster_path\":\"/p.jpg\",\"backdrop_path\":null,\"vote_average\":7.7},"
                + "{\"id\":2,\"title\":\"\"},{\"id\":0,\"title\":\"No id\"}]}");
        List<Suggestions.Title> m = Suggestions.parseDiscover(movie, false);
        assertEquals(1, m.size());
        assertEquals("Druk", m.get(0).name);
        assertEquals("2020", m.get(0).year);
        assertEquals("https://image.tmdb.org/t/p/w185/p.jpg", m.get(0).poster);
        assertEquals("", m.get(0).backdrop);
        assertEquals(7.7, m.get(0).rating, 0.001);

        JSONObject tv = new JSONObject("{\"results\":[{\"id\":5,\"name\":\"Borgen\",\"first_air_date\":\"\"}]}");
        List<Suggestions.Title> s = Suggestions.parseDiscover(tv, true);
        assertEquals("Borgen", s.get(0).name);
        assertEquals("", s.get(0).year);
        assertTrue(s.get(0).tv);
        assertTrue(Suggestions.parseDiscover(new JSONObject("{}"), true).isEmpty());
    }

    @Test
    public void mixTakesTurnsMergesDuplicatesAndStopsAtMax() {
        Suggestions.Service a = Suggestions.parseService("A|a");
        Suggestions.Service b = Suggestions.parseService("B|b");
        List<Suggestions.Title> la = Arrays.asList(title(1), title(2), title(3));
        List<Suggestions.Title> lb = Arrays.asList(title(10), title(2));
        List<Suggestions.Title> out = Suggestions.mix(Arrays.asList(la, lb), Arrays.asList(a, b), 3, (t, sv) -> true);
        assertEquals(3, out.size());
        assertEquals(1, out.get(0).id);
        assertEquals(10, out.get(1).id);
        assertEquals(2, out.get(2).id);
        assertEquals(Arrays.asList(a, b), out.get(2).services);
    }

    @Test
    public void discoverAsksForSubscriptionTitlesInTheRegion() {
        String p = Suggestions.discoverPath(true, 8, "DK", "da-DK", 50, null, 0, null);
        assertTrue(p.startsWith("/discover/tv?"));
        assertTrue(p.contains("watch_region=DK"));
        assertTrue(p.contains("with_watch_providers=8"));
        assertTrue(p.contains("with_watch_monetization_types=flatrate"));
        assertTrue(p.contains("language=da-DK"));
        assertTrue(p.contains("vote_count.gte=50"));
    }

    @Test
    public void mixLeavesOutTitlesThatAreOnlyRentedOnAService() {
        Suggestions.Service a = Suggestions.parseService("A|a");
        Suggestions.Service b = Suggestions.parseService("B|b");
        List<Suggestions.Title> la = Arrays.asList(title(1), title(2));
        List<Suggestions.Title> lb = Arrays.asList(title(2), title(3));
        // Title 2 streams on A only; B merely rents it.
        List<Suggestions.Title> out = Suggestions.mix(Arrays.asList(la, lb), Arrays.asList(a, b), 10,
                (t, sv) -> !(t.id == 2 && sv == b));
        assertEquals(3, out.size());
        assertEquals(Arrays.asList(a), out.get(1).services);
        // Offered by B first and refused there, it still comes in for A.
        la = Arrays.asList(title(1), title(2));
        lb = Arrays.asList(title(2), title(3));
        out = Suggestions.mix(Arrays.asList(lb, la), Arrays.asList(b, a), 10, (t, sv) -> !(t.id == 2 && sv == b));
        Suggestions.Title two = null;
        for (Suggestions.Title t : out) if (t.id == 2) two = t;
        assertEquals(Arrays.asList(a), two.services);
    }

    @Test
    public void detailsReadSeasonsForSeriesAndTheFirstActors() throws Exception {
        Suggestions.Title from = title(124364);
        from.tv = true;
        assertEquals("/tv/124364?append_to_response=aggregate_credits%2Cvideos"
                + "&include_video_language=da%2Cen%2Cnull&language=da-DK",
                Suggestions.detailsPath(from, "da-DK"));
        JSONObject series = new JSONObject("{\"number_of_seasons\":3,\"number_of_episodes\":30,"
                + "\"aggregate_credits\":{\"cast\":[{\"name\":\"Harold Perrineau\"},{\"name\":\"Catalina Sandino Moreno\"},"
                + "{\"name\":\" \"},{\"name\":\"Harold Perrineau\"},{\"name\":\"Eion Bailey\"}]}}");
        Suggestions.Details d = Suggestions.parseDetails(series, true, 2);
        assertEquals(3, d.seasons);
        assertEquals(30, d.episodes);
        assertEquals(Arrays.asList("Harold Perrineau", "Catalina Sandino Moreno"), d.cast);
        // Blank and repeated names are skipped.
        assertEquals(Arrays.asList("Harold Perrineau", "Catalina Sandino Moreno", "Eion Bailey"),
                Suggestions.parseDetails(series, true, 5).cast);

        // A movie's cast is under credits, and it has no seasons.
        JSONObject movie = new JSONObject("{\"number_of_seasons\":9,\"runtime\":152,\"credits\":{\"cast\":[{\"name\":\"Christian Bale\"}]}}");
        Suggestions.Details m = Suggestions.parseDetails(movie, false, 5);
        assertEquals(0, m.seasons);
        assertEquals(152, m.runtime);
        assertEquals(0, d.runtime);
        assertEquals(Arrays.asList("Christian Bale"), m.cast);
        assertTrue(Suggestions.parseDetails(new JSONObject("{}"), false, 5).cast.isEmpty());
    }

    @Test
    public void readsActorIdsAndASeriesNextAndLastEpisode() throws Exception {
        JSONObject series = new JSONObject("{\"number_of_seasons\":3,"
                + "\"next_episode_to_air\":{\"air_date\":\"2026-11-14\",\"season_number\":3,\"episode_number\":5},"
                + "\"last_episode_to_air\":{\"air_date\":\"2026-11-07\",\"season_number\":3,\"episode_number\":4},"
                + "\"aggregate_credits\":{\"cast\":[{\"id\":10,\"name\":\"A\"},{\"id\":11,\"name\":\"A\"},{\"id\":12,\"name\":\"B\"}]}}");
        Suggestions.Details d = Suggestions.parseDetails(series, true, 5);
        assertEquals(Arrays.asList("A", "B"), d.cast);
        assertEquals(Arrays.asList(10, 12), d.castIds);
        assertEquals("2026-11-14", d.next.date);
        assertEquals(3, d.next.season);
        assertEquals(5, d.next.number);
        assertEquals("2026-11-07", d.last.date);
        assertEquals(4, d.last.number);
        assertEquals("", Suggestions.parseDetails(new JSONObject("{}"), true, 5).next.date);
    }

    @Test
    public void readsAnActorsFilmsAndSeries() throws Exception {
        assertEquals("/person/287?append_to_response=combined_credits&language=da-DK",
                Suggestions.personPath(287, "da-DK", true));
        assertEquals("/person/287?language=en-US", Suggestions.personPath(287, "en-US", false));
        JSONObject credits = new JSONObject("{\"cast\":["
                + "{\"media_type\":\"movie\",\"id\":550,\"title\":\"Fight Club\",\"release_date\":\"1999-10-15\",\"popularity\":30,\"vote_count\":30000},"
                + "{\"media_type\":\"tv\",\"id\":1,\"name\":\"Talk\",\"genre_ids\":[10767],\"popularity\":90,\"vote_count\":900},"
                + "{\"media_type\":\"movie\",\"id\":2,\"title\":\"Doc\",\"character\":\"Himself\",\"popularity\":80,\"vote_count\":900},"
                + "{\"media_type\":\"movie\",\"id\":3,\"title\":\"Tiny\",\"popularity\":70,\"vote_count\":3},"
                + "{\"media_type\":\"tv\",\"id\":4,\"name\":\"Friends\",\"first_air_date\":\"1994-09-22\",\"popularity\":60,\"vote_count\":9000},"
                + "{\"media_type\":\"movie\",\"id\":550,\"title\":\"Fight Club\",\"popularity\":30,\"vote_count\":30000}]}");
        List<Suggestions.Title> titles = Suggestions.parseCredits(credits, 50);
        // Most popular first; talk shows, appearances as themselves, few votes and repeats are left out.
        assertEquals(2, titles.size());
        assertEquals("Friends", titles.get(0).name);
        assertTrue(titles.get(0).tv);
        assertEquals("Fight Club", titles.get(1).name);
        assertEquals("1999", titles.get(1).year);
        assertTrue(!titles.get(1).tv);

        // The person request brings the credits along, with the photo, biography and birth.
        JSONObject person = new JSONObject("{\"name\":\"Brad Pitt\",\"profile_path\":\"/p.jpg\","
                + "\"biography\":\"First line.\\n\\nSecond  line.\",\"birthday\":\"1963-12-18\","
                + "\"place_of_birth\":\"Shawnee, Oklahoma, USA\",\"deathday\":null,\"combined_credits\":" + credits + "}");
        Suggestions.Person p = Suggestions.parsePerson(person, 50);
        assertEquals("Brad Pitt", p.name);
        assertEquals("https://image.tmdb.org/t/p/w185/p.jpg", p.photo);
        assertEquals("First line. Second line.", p.bio);
        assertEquals("1963-12-18", p.born);
        assertEquals("Shawnee, Oklahoma, USA", p.place);
        assertEquals("", p.died);
        assertEquals(2, p.credits.size());
        assertTrue(Suggestions.parsePerson(new JSONObject("{}"), 50).credits.isEmpty());
    }

    @Test
    public void picksTheTrailerFromTmdbVideos() throws Exception {
        JSONObject json = new JSONObject("{\"videos\":{\"results\":["
                + "{\"site\":\"YouTube\",\"key\":\"clip\",\"type\":\"Clip\",\"iso_639_1\":\"da\",\"official\":true},"
                + "{\"site\":\"Vimeo\",\"key\":\"vimeo\",\"type\":\"Trailer\",\"iso_639_1\":\"da\",\"official\":true},"
                + "{\"site\":\"YouTube\",\"key\":\"teaserDa\",\"type\":\"Teaser\",\"iso_639_1\":\"da\",\"official\":true},"
                + "{\"site\":\"YouTube\",\"key\":\"fanEn\",\"type\":\"Trailer\",\"iso_639_1\":\"en\",\"official\":false},"
                + "{\"site\":\"YouTube\",\"key\":\"officialEn\",\"type\":\"Trailer\",\"iso_639_1\":\"en\",\"official\":true}]}}");
        // A trailer beats a teaser, an official one a fan upload; Vimeo and clips are skipped.
        assertEquals("officialEn", Suggestions.trailer(json, "da-DK"));
        assertEquals("officialEn", Suggestions.parseDetails(json, false, 5, "da-DK").trailer);
        JSONObject danish = new JSONObject("{\"videos\":{\"results\":["
                + "{\"site\":\"YouTube\",\"key\":\"en\",\"type\":\"Trailer\",\"iso_639_1\":\"en\",\"official\":true},"
                + "{\"site\":\"YouTube\",\"key\":\"da\",\"type\":\"Trailer\",\"iso_639_1\":\"da\",\"official\":true}]}}");
        assertEquals("da", Suggestions.trailer(danish, "da-DK"));
        assertEquals("en", Suggestions.trailer(danish, "en-GB"));
        assertEquals("", Suggestions.trailer(new JSONObject("{}"), "da-DK"));
    }

    @Test
    public void flatrateReadsOnlyTheRegionsSubscriptions() throws Exception {
        JSONObject json = new JSONObject("{\"results\":{\"DK\":{\"buy\":[{\"provider_id\":76}],"
                + "\"flatrate\":[{\"provider_id\":337}]},\"SE\":{\"flatrate\":[{\"provider_id\":76}]}}}");
        assertEquals(new java.util.TreeSet<>(Arrays.asList(337)), Suggestions.flatrate(json, "DK"));
        assertTrue(Suggestions.flatrate(json, "NO").isEmpty());
        assertTrue(Suggestions.flatrate(new JSONObject("{}"), "DK").isEmpty());
    }

    @Test
    public void drtvLinesAreMarked() {
        Suggestions.Service dr = Suggestions.parseService(" drtv:DRTV|dk.dr.tvplayer");
        assertEquals(Suggestions.FROM_DRTV, dr.source);
        assertTrue(dr.own());
        assertArrayEquals(new String[] {"DRTV"}, dr.names);
        assertEquals("dk.dr.tvplayer", dr.pkg);
        assertTrue(!Suggestions.parseService("Netflix|n").own());
        assertEquals(Suggestions.FROM_VIAPLAY, Suggestions.parseService("viaplay:Viaplay|v").source);
    }

    @Test
    public void parsesDrtvFilmsAndSeriesWithSmallImages() throws Exception {
        String img = "https://x/ResizeImage/$value?Format='jpg'&Width=1440&Height=2160&ImageId='1'";
        JSONObject json = new JSONObject("{\"items\":["
                + "{\"id\":\"1\",\"type\":\"program\",\"title\":\"Mass\",\"path\":\"/program/mass_1\","
                + "\"releaseYear\":2021,\"shortDescription\":\"Et drama\",\"images\":{\"poster\":\"" + img + "\"}},"
                + "{\"id\":\"2\",\"type\":\"show\",\"title\":\"Hoest\",\"path\":\"/serie/hoest_2\",\"releaseYear\":null},"
                + "{\"id\":\"3\",\"type\":\"season\",\"title\":\"Kragepigen\",\"path\":\"/saeson/kragepigen_3\"},"
                + "{\"id\":\"4\",\"type\":\"channel\",\"title\":\"DR1\",\"path\":\"/kanal/dr1\"}]}");
        List<Suggestions.Title> films = Suggestions.parseDrtv(json, false);
        assertEquals(1, films.size());
        assertEquals("/program/mass_1", films.get(0).drPath);
        assertEquals("2021", films.get(0).year);
        assertEquals(0, films.get(0).id);
        assertTrue(films.get(0).poster.contains("Width=184&Height=276"));
        List<Suggestions.Title> series = Suggestions.parseDrtv(json, true);
        assertEquals(2, series.size());
        assertEquals("", series.get(0).year);
    }

    @Test
    public void youseeLinesAreMarked() {
        Suggestions.Service y = Suggestions.parseService("yousee:YouSee Play,YouSee|dk.yousee.tv.leanback");
        assertEquals(Suggestions.FROM_YOUSEE, y.source);
        assertTrue(y.own());
        assertArrayEquals(new String[] {"YouSee Play", "YouSee"}, y.names);
        assertEquals(Suggestions.YOUSEE, y.pkg);
    }

    @Test
    public void youseeRowUrlAsksForTheRowAndThePackages() {
        assertEquals("https://secure.yousee.tv/rest/movie/movieinfo?apiversion=2&collectionid=abc"
                + "&onlypremiumsvod=33567708&flavour=yousee&limit=30",
                Suggestions.youseeRowUrl(false, "abc", "33567708", 30));
        assertEquals("https://secure.yousee.tv/rest/movie/tvshow?apiversion=2&collectionid=abc&flavour=yousee&limit=5",
                Suggestions.youseeRowUrl(true, "abc", "", 5));
    }

    @Test
    public void parsesYouseeFilmsWithoutRentals() throws Exception {
        long now = 1796112803L;
        JSONObject json = new JSONObject("{\"total\":3,\"movies\":["
                + "{\"id\":\"COYM0000000000000098\",\"title\":\"By Any Means [YouSee Premiere]\",\"tvod\":true,"
                + "\"svod\":false,\"year\":\"2026\"},"
                + "{\"id\":\"CODR0000000000096358\",\"url_id\":\"the-marksman\",\"title\":\"The Marksman\","
                + "\"tvod\":false,\"svod\":true,\"upcoming\":false,\"year\":\"2021\","
                + "\"release_date\":\"2021-01-15T00:00:00+01:00\",\"summary_medium\":\"Ranchejeren Jim\","
                + "\"age_rating\":\"11\",\"genres\":[\"Action\",\"Thriller\"],"
                + "\"cover_prefix\":\"http://cloud.yousee.tv/covers/\","
                + "\"cover_prefix_secure\":\"https://secure.cloud.yousee.tv/covers/\","
                + "\"covers\":{\"small\":\"87x117/m.jpg\",\"xlarge\":\"254x365/m.jpg\"},"
                + "\"backdrop\":\"https://vod-images.example/b.jpg\",\"available_to_unix\":1898756200},"
                + "{\"id\":\"COSK1\",\"title\":\"Gone\",\"available_to_unix\":1700000000},"
                + "{\"id\":\"COSK2\",\"title\":\"Soon\",\"upcoming\":true}]}");
        List<Suggestions.Title> films = Suggestions.parseYousee(json, false, now);
        assertEquals(1, films.size());
        Suggestions.Title t = films.get(0);
        assertEquals("The Marksman", t.name);
        assertEquals("/medie/film/CODR0000000000096358", t.youseePath);
        assertEquals("2021", t.year);
        assertEquals("2021-01-15", t.date);
        assertEquals("11", t.age);
        assertEquals("Ranchejeren Jim", t.overview);
        assertEquals("https://secure.cloud.yousee.tv/covers/254x365/m.jpg", t.poster);
        assertEquals("https://vod-images.example/b.jpg", t.backdrop);
        assertTrue(t.tags.contains("thriller"));
        assertEquals(0, t.id);
    }

    @Test
    public void parsesYouseeSeriesFromEitherListName() throws Exception {
        String one = "{\"id\":\"babylon-berlin-dr\",\"title\":\"Babylon Berlin\","
                + "\"artwork\":{\"medium_secure\":\"https://img.example/a.jpg\"},"
                + "\"imageprefix_secure\":\"https://img.example/\",\"images_sixteenbynine\":{\"large\":\"w.jpg\"}}";
        for (String list : new String[] {"series", "tvshows"}) {
            List<Suggestions.Title> got = Suggestions.parseYousee(
                    new JSONObject("{\"" + list + "\":[" + one + "]}"), true, 0);
            assertEquals(1, got.size());
            assertEquals("/medie/serie/babylon-berlin-dr", got.get(0).youseePath);
            assertEquals("https://img.example/a.jpg", got.get(0).poster);
            assertEquals("https://img.example/w.jpg", got.get(0).backdrop);
            assertTrue(got.get(0).tv);
        }
        assertTrue(Suggestions.parseYousee(new JSONObject("{\"movies\":[" + one + "]}"), true, 0).isEmpty());
    }

    @Test
    public void drtvAudiencesBecomeAgeLabels() throws Exception {
        assertEquals("15", Suggestions.drtvAge(new JSONObject("{\"code\":\"DR-Voksen\",\"name\":\"Voksen\"}")));
        assertEquals("7", Suggestions.drtvAge(new JSONObject("{\"code\":\"DR-Ultra\"}")));
        assertEquals("A", Suggestions.drtvAge(new JSONObject("{\"code\":\"DR-Ramasjang\"}")));
        assertEquals("", Suggestions.drtvAge(null));
        List<Suggestions.Title> got = Suggestions.parseDrtv(new JSONObject("{\"items\":[{\"type\":\"program\","
                + "\"title\":\"Druk\",\"path\":\"/program/druk_1\",\"classification\":{\"code\":\"DR-Voksen\"}}]}"), false);
        assertEquals("15", got.get(0).age);
    }

    @Test
    public void youseeTitlesGetImdbsRatingAndLoseThePackageName() throws Exception {
        List<Suggestions.Title> got = Suggestions.parseYousee(new JSONObject("{\"movies\":[{\"id\":\"COYM1\","
                + "\"title\":\"Hit Man [YouSee Premiere]\",\"age_rating\":\"15\","
                + "\"ratings\":[{\"source\":\"other\",\"rating\":3},{\"source\":\"imdb\",\"rating\":6.5,\"max\":10}]}]}"),
                false, 0);
        assertEquals("Hit Man", got.get(0).name);
        assertEquals(6.5, got.get(0).rating, 0.001);
        assertEquals("15", got.get(0).age);
    }

    @Test
    public void youseeSeriesTakeAgeYearAndCoverFromTheirSeasons() throws Exception {
        String series = "{\"tvshows\":[{\"id\":\"matador-dr\",\"name\":\"Matador\",\"year\":0,\"packages\":["
                + "{\"tvod\":true,\"age_rating\":15,\"year\":1990},"
                + "{\"tvod\":false,\"age_rating\":0,\"year\":1978,\"cover_prefix_secure\":\"https://img.example/\","
                + "\"covers\":{\"xlarge\":\"m.jpg\"}}]},"
                + "{\"id\":\"rent-only\",\"name\":\"Rent only\",\"packages\":[{\"tvod\":true,\"age_rating\":11}]}]}";
        List<Suggestions.Title> got = Suggestions.parseYousee(new JSONObject(series), true, 0);
        assertEquals(1, got.size());
        assertEquals("Matador", got.get(0).name);
        assertEquals("A", got.get(0).age);
        assertEquals("1978", got.get(0).year);
        assertEquals("https://img.example/m.jpg", got.get(0).poster);
    }

    @Test
    public void mixMergesTheSameTitleFromDrtvAndTmdbByName() {
        Suggestions.Service dr = Suggestions.parseService("drtv:DRTV|dk.dr.tvplayer");
        Suggestions.Service nf = Suggestions.parseService("Netflix|com.netflix.ninja");
        Suggestions.Title fromDr = title(0);
        fromDr.name = "Midsommar";
        fromDr.drPath = "/program/midsommar_9";
        Suggestions.Title fromTmdb = title(530385);
        fromTmdb.name = "Midsommar";
        fromTmdb.year = "2019";
        fromTmdb.rating = 7.1;
        List<Suggestions.Title> out = Suggestions.mix(Arrays.asList(Arrays.asList(fromDr), Arrays.asList(fromTmdb)),
                Arrays.asList(dr, nf), 10, (t, sv) -> true);
        assertEquals(1, out.size());
        assertEquals(Arrays.asList(dr, nf), out.get(0).services);
        assertEquals(530385, out.get(0).id);
        assertEquals("/program/midsommar_9", out.get(0).drPath);
        assertEquals(7.1, out.get(0).rating, 0.001);
    }

    @Test
    public void wikidataIdsLandOnTheRightTitles() throws Exception {
        Suggestions.Title movie = title(157336);
        Suggestions.Title show = title(1396);
        show.tv = true;
        Suggestions.Title other = title(1396);
        String q = Suggestions.wikidataQuery(Arrays.asList(movie, show, title(0)));
        assertTrue(q.contains("VALUES ?m { \"157336\" }"));
        assertTrue(q.contains("VALUES ?t { \"1396\" }"));
        JSONObject json = new JSONObject("{\"results\":{\"bindings\":["
                + "{\"m\":{\"value\":\"157336\"},\"netflix\":{\"value\":\"70305903\"}},"
                + "{\"t\":{\"value\":\"1396\"},\"netflix\":{\"value\":\"70143836\"},\"disney\":{\"value\":\"abc\"}},"
                + "{\"t\":{\"value\":\"1396\"},\"netflix\":{\"value\":\"99999999\"}}]}}");
        Suggestions.applyWikidata(json, Arrays.asList(movie, show, other));
        assertEquals("70305903", movie.netflixId);
        assertEquals("70143836", show.netflixId);
        assertEquals("abc", show.disneyId);
        assertEquals("", other.netflixId);
        assertEquals("what-we-do-in-the-shadows", Suggestions.slug("What We Do in the Shadows"));
    }

    @Test
    public void genresMatchTmdbIdsAndDrWords() throws Exception {
        Suggestions.Genre crime = genre("crime");
        Suggestions.Genre fun = genre("entertainment");
        assertTrue(!fun.offered(false));
        assertTrue(fun.offered(true));
        assertTrue(Suggestions.discoverPath(false, 8, "DK", "da-DK", 50, Arrays.asList(crime), 0, null).contains("&with_genres=80%7C53"));
        assertTrue(Suggestions.discoverPath(true, 8, "DK", "da-DK", 50, Arrays.asList(crime), 0, null).contains("&with_genres=80%7C9648"));

        JSONObject tmdb = new JSONObject("{\"results\":[{\"id\":1,\"title\":\"Heat\",\"genre_ids\":[28,53]}]}");
        Suggestions.Title heat = Suggestions.parseDiscover(tmdb, false).get(0);
        assertTrue(crime.matches(heat));
        assertTrue(!genre("comedy").matches(heat));

        JSONObject dr = new JSONObject("{\"items\":["
                + "{\"type\":\"program\",\"title\":\"Police\",\"path\":\"/program/police_1\","
                + "\"keywords\":[\"editorialptaxtop_film\",\"editorialptaxsub_thriller/krimi\",\"mood_sjovt\"]},"
                + "{\"type\":\"show\",\"title\":\"Bagedysten\",\"path\":\"/serie/bagedysten_2\","
                + "\"categories\":[\"dr1\",\"underholdning\"]}]}");
        Suggestions.Title police = Suggestions.parseDrtv(dr, false).get(0);
        Suggestions.Title bake = Suggestions.parseDrtv(dr, true).get(0);
        assertTrue(crime.matches(police));
        assertTrue(!genre("comedy").matches(police));
        assertTrue(fun.matches(bake));
        assertEquals(1, fun.filter(Arrays.asList(police, bake)).size());
    }

    @Test
    public void severalGenresKeepOnlyTitlesWithAllOfThem() throws Exception {
        Suggestions.Genre drama = genre("drama"), comedy = genre("comedy"), crime = genre("crime");
        // Single-id genres go to TMDb as "all of" (comma); a genre with several ids is left to matchingAll.
        assertEquals("18%2C35", Suggestions.withGenres(false, Arrays.asList(drama, comedy)));
        assertEquals("18", Suggestions.withGenres(false, Arrays.asList(drama, crime)));
        assertEquals("80%7C53", Suggestions.withGenres(false, Arrays.asList(crime)));
        assertEquals("", Suggestions.withGenres(false, Collections.<Suggestions.Genre>emptyList()));

        JSONObject tmdb = new JSONObject("{\"results\":["
                + "{\"id\":1,\"title\":\"Both\",\"genre_ids\":[18,35]},"
                + "{\"id\":2,\"title\":\"Drama\",\"genre_ids\":[18]},"
                + "{\"id\":3,\"title\":\"Comedy\",\"genre_ids\":[35]}]}");
        List<Suggestions.Title> titles = Suggestions.parseDiscover(tmdb, false);
        List<Suggestions.Title> both = Suggestions.matchingAll(Arrays.asList(drama, comedy), titles);
        assertEquals(1, both.size());
        assertEquals("Both", both.get(0).name);
        assertEquals(3, Suggestions.matchingAll(Collections.<Suggestions.Genre>emptyList(), titles).size());
    }

    @Test
    public void romanceIsAGenreForMoviesAndKeywordsForSeries() {
        Suggestions.Genre romance = null, comedy = null;
        for (Suggestions.Genre g : Suggestions.GENRES) {
            if (g.key.equals("romance")) romance = g;
            if (g.key.equals("comedy")) comedy = g;
        }
        assertTrue(romance.offered(false));
        assertTrue(romance.offered(true));
        assertEquals("10749", Suggestions.withGenres(false, Arrays.asList(romance)));
        assertEquals("", Suggestions.withKeywords(false, Arrays.asList(romance)));
        assertTrue(romance.names("romantik"));

        String path = Suggestions.discoverPath(true, 8, "DK", "da-DK", 50, Arrays.asList(comedy, romance), 0, "");
        assertTrue(path, path.contains("&with_genres=35&with_keywords=9840%7C210589"));
        assertEquals(Arrays.asList(comedy), Suggestions.byIds(true, Arrays.asList(comedy, romance)));
        assertFalse(romance.byIds(true));
    }

    @Test
    public void parsesViaplaySubscriptionTitlesAndFindsGenrePages() throws Exception {
        String api = Suggestions.VIAPLAY_API;
        JSONObject page = new JSONObject("{\"_links\":{\"viaplay:categoryFilters\":["
                + "{\"href\":\"" + api + "/serier/alle\"},{\"href\":\"" + api + "/serier/dokumentarserier\"},"
                + "{\"href\":\"" + api + "/serier/science-fiction\"},{\"href\":\"" + api + "/serier/underholdning\"}]},"
                + "\"_embedded\":{\"viaplay:blocks\":[{\"type\":\"list\",\"_links\":{\"next\":{\"href\":\""
                + api + "/serier/alle?blockId=x&partial=1&pageNumber=2\"}},\"_embedded\":{\"viaplay:products\":["
                + "{\"type\":\"series\",\"publicPath\":\"robinson-ekspeditionen\","
                + "\"system\":{\"availability\":{\"svod\":{\"start\":\"2026-01-01T00:00:00.000Z\",\"end\":\"2027-01-01T00:00:00.000Z\"}}},"
                + "\"content\":{\"series\":{\"title\":\"Robinson Ekspeditionen\",\"synopsis\":\"22 deltagere\"},"
                + "\"production\":{\"year\":2026},\"imdb\":{\"rating\":\"6,1\"},"
                + "\"localParentalRating\":\"11\",\"parentalRating\":\"12\","
                + "\"images\":{\"boxart\":{\"url\":\"https://i/x.jpg?width=199&height=298\"}}},"
                + "\"_links\":{\"viaplay:genres\":[{\"title\":\"Reality\"},{\"title\":\"Underholdning\"}]}},"
                + "{\"type\":\"series\",\"publicPath\":\"rental\",\"system\":{\"availability\":{}},"
                + "\"content\":{\"title\":\"Only for rent\"}},"
                + "{\"type\":\"movie\",\"publicPath\":\"a-film\","
                + "\"system\":{\"availability\":{\"svod\":{\"start\":\"2026-01-01T00:00:00.000Z\"}}},"
                + "\"content\":{\"title\":\"A film\"}}]}}]}}");
        List<Suggestions.Title> series = Suggestions.parseViaplay(page, true, "2026-10-23T20:00:00.000Z");
        assertEquals(1, series.size());
        Suggestions.Title r = series.get(0);
        assertEquals("Robinson Ekspeditionen", r.name);
        assertEquals("2026", r.year);
        assertEquals(6.1, r.rating, 0.001);
        assertEquals("11", r.age);
        assertEquals("/serier/robinson-ekspeditionen", r.viaplayPath);
        assertTrue(r.poster.endsWith("width=184&height=276"));
        assertTrue(genre("entertainment").matches(r));
        assertEquals("/film/a-film", Suggestions.parseViaplay(page, false, "2026-10-23T20:00:00.000Z").get(0).viaplayPath);
        // Not yet in the subscription.
        assertTrue(Suggestions.parseViaplay(page, true, "2025-12-31T00:00:00.000Z").isEmpty());
        assertTrue(Suggestions.viaplayNext(page).endsWith("pageNumber=2"));
        assertEquals(api + "/serier/dokumentarserier", Suggestions.viaplayGenreUrl(page, genre("documentary")));
        assertEquals(api + "/serier/science-fiction", Suggestions.viaplayGenreUrl(page, genre("scifi")));
        assertNull(Suggestions.viaplayGenreUrl(page, genre("animation")));
    }

    @Test
    public void movieOfTheNightLinksForSubscriptionsInTheCountry() throws Exception {
        Suggestions.Title batman = title(272);
        assertEquals("https://api.movieofthenight.com/v4/shows/movie/272?country=dk&series_granularity=show",
                Suggestions.motnPath(batman, "DK"));
        JSONObject json = new JSONObject("{\"streamingOptions\":{\"dk\":["
                + "{\"service\":{\"id\":\"apple\"},\"type\":\"rent\",\"link\":\"https://tv.apple.com/x\"},"
                + "{\"service\":{\"id\":\"hbo\"},\"type\":\"addon\",\"link\":\"https://www.primevideo.com/x\"},"
                + "{\"service\":{\"id\":\"hbo\"},\"type\":\"subscription\",\"link\":\"https://play.max.com/movie/abc\"},"
                + "{\"service\":{\"id\":\"netflix\"},\"type\":\"subscription\",\"link\":\"https://www.netflix.com/title/70021642/\"},"
                + "{\"service\":{\"id\":\"prime\"},\"type\":\"subscription\",\"link\":\"https://app.primevideo.com/detail?gti=g\"},"
                + "{\"service\":{\"id\":\"apple\"},\"type\":\"subscription\",\"link\":\"https://tv.apple.com/dk/movie/m/umc.cmc.1\"}],"
                + "\"se\":[{\"service\":{\"id\":\"disney\"},\"type\":\"subscription\",\"link\":\"https://www.disneyplus.com/x\"}]}}");
        java.util.Map<String, String> links = Suggestions.parseMotn(json, "DK");
        assertEquals(4, links.size());
        assertEquals("https://tv.apple.com/dk/movie/m/umc.cmc.1", links.get(Suggestions.APPLE));
        assertEquals("https://app.primevideo.com/detail?gti=g", links.get(Suggestions.PRIME));
        assertEquals("https://play.max.com/movie/abc", links.get(Suggestions.HBO));
        assertEquals("https://www.netflix.com/title/70021642/", links.get(Suggestions.NETFLIX));
        assertNull(Suggestions.motnService(Suggestions.VIAPLAY));
        assertTrue(Suggestions.parseMotn(new JSONObject("{}"), "DK").isEmpty());
    }

    @Test
    public void topRatedAsksTmdbAndFiltersTheRest() {
        assertTrue(Suggestions.discoverPath(false, 8, "DK", "da-DK", 50, null, 7.0, null).contains("&vote_average.gte=7.0"));
        assertTrue(!Suggestions.discoverPath(false, 8, "DK", "da-DK", 50, null, 0, null).contains("vote_average"));
        Suggestions.Title good = title(1), poor = title(2), unrated = title(3);
        good.rating = 7.4;
        poor.rating = 6.9;
        assertEquals(Arrays.asList(good), Suggestions.rated(Arrays.asList(good, poor, unrated), 7.0));
    }

    @Test
    public void ageGroupAsksTmdbForItsLabelsAndFiltersTheRest() {
        String p = Suggestions.discoverPath(true, 8, "DK", "da-DK", 50, null, 0, "A|7");
        assertTrue(p.contains("&certification_country=DK&certification=A%7C7&"));
        assertTrue(!Suggestions.discoverPath(true, 8, "DK", "da-DK", 50, null, 0, "").contains("certification"));
        assertTrue(Suggestions.discoverPath(false, 8, "GB", "en-GB", 50, null, 0, "12A").contains("certification=12A&"));
        Suggestions.Title all = title(1), seven = title(2), fifteen = title(3), none = title(4), british = title(5);
        all.age = "A";
        seven.age = "7";
        fifteen.age = "15";
        british.age = "12";
        List<Suggestions.Title> row = Arrays.asList(all, seven, fifteen, none, british);
        assertEquals(Arrays.asList(all, seven), Suggestions.forAge(row, "A|7"));
        assertEquals(Arrays.asList(fifteen), Suggestions.forAge(row, "15"));
        assertEquals(Arrays.asList(), Suggestions.forAge(row, "11"));
        assertEquals(row, Suggestions.forAge(row, ""));
    }

    @Test
    public void rowsSortByDateOrRatingAndKeepThePopularOrderOtherwise() {
        Suggestions.Title a = title(1), b = title(2), c = title(3), d = title(4);
        a.date = "2019-07-24";
        a.rating = 7.4;
        b.date = "2026-03-01";
        b.rating = 8.6;
        c.date = "2021";
        d.rating = 9.0;
        List<Suggestions.Title> row = Arrays.asList(a, b, c, d);
        assertEquals(row, Suggestions.sorted(row, Suggestions.POPULAR));
        assertEquals(Arrays.asList(b, c, a, d), Suggestions.sorted(row, Suggestions.NEWEST));
        assertEquals(Arrays.asList(d, b, a, c), Suggestions.sorted(row, Suggestions.RATING));
        assertEquals(Arrays.asList(a, b, c, d), row);
    }

    @Test
    public void searchLinksForPrimeAndHboOnly() {
        assertEquals("https://app.primevideo.com/search?phrase=The%20Joy%20of%20Painting",
                Suggestions.searchUrl(Suggestions.PRIME, "The Joy of Painting"));
        assertEquals("https://play.hbomax.com/search/result?q=R%C3%B8d%20%26%20Hvid",
                Suggestions.searchUrl(Suggestions.HBO, "Rød & Hvid"));
        assertNull(Suggestions.searchUrl(Suggestions.NETFLIX, "Animals"));
    }

    private static Suggestions.Genre genre(String key) {
        for (Suggestions.Genre g : Suggestions.GENRES) if (g.key.equals(key)) return g;
        throw new AssertionError(key);
    }

    private static Suggestions.Title title(int id) {
        Suggestions.Title t = new Suggestions.Title();
        t.id = id;
        t.name = "T" + id;
        return t;
    }
}
