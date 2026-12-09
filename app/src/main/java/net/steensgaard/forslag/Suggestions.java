package net.steensgaard.forslag;

import org.json.JSONArray;
import org.json.JSONObject;

import java.util.ArrayList;
import java.util.Collections;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.TreeSet;

/**
 * Everything about the suggestions that does not need Android: services and genres, the requests to TMDb, DRTV,
 * Viaplay, Wikidata and Movie of the Night and their answers, and mixing, filtering and sorting the rows.
 */
final class Suggestions {
    private Suggestions() {}

    static final String NETFLIX = "com.netflix.ninja", DISNEY = "com.disney.disneyplus", DRTV = "dk.dr.tvplayer",
            VIAPLAY = "com.viaplay.android", HBO = "com.wbd.stream",
            PRIME = "com.amazon.amazonvideo.livingroom", APPLE = "com.apple.atve.androidtv.appletv",
            YOUSEE = "dk.yousee.tv.leanback";
    /** Where a service's titles come from: TMDb, or the service's own catalogue. */
    static final String FROM_TMDB = "tmdb", FROM_DRTV = "drtv", FROM_VIAPLAY = "viaplay", FROM_YOUSEE = "yousee";

    /** One line of the services list in config.xml, and the TMDb provider it matched. */
    static final class Service {
        final String[] names;
        final String pkg;
        /** FROM_TMDB, FROM_DRTV, FROM_VIAPLAY or FROM_YOUSEE. */
        final String source;
        int providerId = -1;
        String providerName;

        Service(String[] names, String pkg, String source) {
            this.names = names;
            this.pkg = pkg;
            this.source = source;
        }

        /** Titles from the service's own catalogue: what it lists is what it streams, and TMDb is not needed. */
        boolean own() {
            return !source.equals(FROM_TMDB);
        }

        /** The name to show: TMDb's once matched, else the first one configured. */
        String label() {
            return providerName != null ? providerName : names[0];
        }
    }

    /** Whether a title really streams on a service; TMDb's discover filter alone also lets through rentals. */
    interface Check {
        boolean on(Title t, Service s);
    }

    static final class Title {
        /** TMDb's id; 0 for a title known only from DRTV. */
        int id;
        boolean tv;
        /** poster and backdrop are full URLs. */
        String name = "", year = "", overview = "", poster = "", backdrop = "";
        /** The release date as TMDb gives it (2019-07-24), or only the year where DR or Viaplay is the source. */
        String date = "";
        double rating;
        /** The age label from the service's own catalogue (Viaplay's "A", "7", "11", "15"); "" where it gives none. */
        String age = "";
        /**
         * What the apps open a title by: Netflix and Disney+ ids from Wikidata, DRTV's, Viaplay's and YouSee's own
         * paths (YouSee's is "/medie/film/{id}" or "/medie/serie/{id}" on play.yousee.dk).
         */
        String netflixId = "", disneyId = "", drPath = "", viaplayPath = "", youseePath = "";
        /** Links to the title by app package, from Movie of the Night, once asked (see motnPath). */
        final Map<String, String> links = new HashMap<>();
        boolean linksAsked;
        /** Seasons and cast for the detail page, from detailsPath; null until a detail page has asked. */
        Details details;
        final List<Service> services = new ArrayList<>();
        /** TMDb's genre ids, and DR's and Viaplay's genre words (lower case), for the genre tabs. */
        final Set<Integer> genres = new HashSet<>();
        final Set<String> tags = new HashSet<>();

        /** Fills in what this title lacks from the same title found on another service. */
        void absorb(Title o) {
            if (id == 0) id = o.id;
            if (rating == 0) rating = o.rating;
            if (age.isEmpty()) age = o.age;
            if (year.isEmpty()) year = o.year;
            if (date.length() < o.date.length()) date = o.date;
            if (overview.isEmpty()) overview = o.overview;
            if (poster.isEmpty()) poster = o.poster;
            if (backdrop.isEmpty()) backdrop = o.backdrop;
            if (drPath.isEmpty()) drPath = o.drPath;
            if (viaplayPath.isEmpty()) viaplayPath = o.viaplayPath;
            if (youseePath.isEmpty()) youseePath = o.youseePath;
            genres.addAll(o.genres);
            tags.addAll(o.tags);
        }

        /** The same title: same kind and folded name, and the same year where both have one. */
        boolean sameAs(Title o) {
            if (id > 0 && o.id > 0) return id == o.id && tv == o.tv;
            return tv == o.tv && fold(name).equals(fold(o.name))
                    && (year.isEmpty() || o.year.isEmpty() || year.equals(o.year));
        }
    }

    /** Lower case, ASCII letters and digits only: "TV 2 Play", "tv2play" and "TV2-Play" are one name. */
    static String fold(String s) {
        StringBuilder b = new StringBuilder();
        for (char c : s.toLowerCase(Locale.ROOT).toCharArray()) {
            if ((c >= 'a' && c <= 'z') || (c >= '0' && c <= '9')) b.append(c);
        }
        return b.toString();
    }

    /**
     * One genre tab: TMDb's genre ids for movies and for series ("" where the genre is not offered, ids joined
     * with | for "any of"), and the words DR and Viaplay use for it in their genres, categories and page names.
     */
    static final class Genre {
        final String key, movieIds, tvIds;
        final String[] words;
        /** TMDb keyword ids for series (joined with |) where TMDb has no such series genre, as for romance. */
        String tvKeywords = "";

        Genre(String key, String movieIds, String tvIds, String... words) {
            this.key = key;
            this.movieIds = movieIds;
            this.tvIds = tvIds;
            this.words = words;
        }

        Genre tvKeywords(String ids) {
            tvKeywords = ids;
            return this;
        }

        boolean offered(boolean tv) {
            return !(tv ? tvIds : movieIds).isEmpty() || (tv && !tvKeywords.isEmpty());
        }

        /** Whether a TMDb title can be checked for this genre from its genre ids; not for keywords alone. */
        boolean byIds(boolean tv) {
            return !(tv ? tvIds : movieIds).isEmpty();
        }

        boolean matches(Title t) {
            for (String id : (t.tv ? tvIds : movieIds).split("\\|")) {
                if (!id.isEmpty() && t.genres.contains(Integer.parseInt(id))) return true;
            }
            for (String tag : t.tags) {
                for (String w : words) {
                    if (tag.contains(w)) return true;
                }
            }
            return false;
        }

        /** Whether a page name such as "dokumentarserier" or "science-fiction" is this genre's. */
        boolean names(String slug) {
            String f = fold(slug);
            for (String w : words) {
                String fw = fold(w);
                if (fw.length() >= 4 && f.contains(fw)) return true;
            }
            return false;
        }

        List<Title> filter(List<Title> titles) {
            List<Title> out = new ArrayList<>();
            for (Title t : titles) {
                if (matches(t)) out.add(t);
            }
            return out;
        }
    }

    /** The titles that match every genre given: Drama and Comedy keep only titles that are both. All when none. */
    static List<Title> matchingAll(List<Genre> genres, List<Title> titles) {
        if (genres == null || genres.isEmpty()) return titles;
        List<Title> out = new ArrayList<>();
        for (Title t : titles) {
            boolean all = true;
            for (Genre g : genres) {
                if (!g.matches(t)) {
                    all = false;
                    break;
                }
            }
            if (all) out.add(t);
        }
        return out;
    }

    /**
     * TMDb's with_genres for the genres chosen, all of them at once: one genre as its ids ("any of", |); several as
     * the single-id genres joined with a comma ("all of"). A genre with several ids can't be put in that, so it is
     * left to matchingAll, unless every genre has several: then the first one's ids. "" for none.
     */
    static String withGenres(boolean tv, List<Genre> genres) {
        if (genres == null || genres.isEmpty()) return "";
        if (genres.size() == 1) return (tv ? genres.get(0).tvIds : genres.get(0).movieIds).replace("|", "%7C");
        StringBuilder b = new StringBuilder();
        for (Genre g : genres) {
            String ids = tv ? g.tvIds : g.movieIds;
            if (ids.isEmpty() || ids.contains("|")) continue;
            if (b.length() > 0) b.append("%2C");
            b.append(ids);
        }
        if (b.length() == 0) return (tv ? genres.get(0).tvIds : genres.get(0).movieIds).replace("|", "%7C");
        return b.toString();
    }

    /** TMDb's with_keywords for the series genres chosen that are keywords, the first such genre's ids; "" for none. */
    static String withKeywords(boolean tv, List<Genre> genres) {
        if (!tv || genres == null) return "";
        for (Genre g : genres) {
            if (!g.tvKeywords.isEmpty()) return g.tvKeywords.replace("|", "%7C");
        }
        return "";
    }

    /** The genres chosen that a TMDb title's genre ids can be checked for; keyword genres were asked of TMDb. */
    static List<Genre> byIds(boolean tv, List<Genre> genres) {
        List<Genre> out = new ArrayList<>();
        for (Genre g : genres) {
            if (g.byIds(tv)) out.add(g);
        }
        return out;
    }

    /** The tabs after "All", in order. TMDb's ids: https://developer.themoviedb.org/reference/genre-movie-list */
    static final Genre[] GENRES = {
        new Genre("drama", "18", "18", "drama"),
        new Genre("comedy", "35", "35", "humor", "komedie", "satire"),
        // TMDb has no romance genre for series; its keywords "romance" and "searching for love" stand in.
        new Genre("romance", "10749", "", "romantik", "romance", "kærlighed", "kaerlighed")
                .tvKeywords("9840|210589"),
        new Genre("crime", "80|53", "80|9648", "krimi", "thriller"),
        new Genre("action", "28|12", "10759", "action", "eventyr"),
        new Genre("scifi", "878|14", "10765", "sci-fi", "science fiction", "fantasy"),
        new Genre("documentary", "99", "99", "dokumentar"),
        new Genre("entertainment", "", "10764|10767", "underholdning", "reality", "quiz"),
        new Genre("family", "10751", "10751|10762", "familie", "boern", "b\u00f8rn", "ramasjang"),
        new Genre("animation", "16", "16", "animation", "tegnefilm"),
    };

    /**
     * "HBO Max,Max|com.wbd.stream", or "drtv:DRTV|dk.dr.tvplayer", "viaplay:Viaplay|com.viaplay.android" and
     * "yousee:YouSee Play|dk.yousee.tv.leanback" for those services' own catalogues; null without a name.
     */
    static Service parseService(String line) {
        line = line.trim();
        String source = FROM_TMDB;
        for (String own : new String[] {FROM_DRTV, FROM_VIAPLAY, FROM_YOUSEE}) {
            if (line.startsWith(own + ":")) {
                source = own;
                line = line.substring(own.length() + 1);
            }
        }
        int bar = line.indexOf('|');
        String names = bar >= 0 ? line.substring(0, bar) : line;
        String pkg = bar >= 0 ? line.substring(bar + 1).trim() : "";
        List<String> list = new ArrayList<>();
        for (String n : names.split(",")) {
            if (!n.trim().isEmpty()) list.add(n.trim());
        }
        return list.isEmpty() ? null : new Service(list.toArray(new String[0]), pkg, source);
    }

    /** Sets providerId on each service from TMDb's /watch/providers results, by id or folded name. */
    static void match(List<Service> services, JSONArray providers) {
        Map<String, JSONObject> byName = new HashMap<>();
        Map<Integer, JSONObject> byId = new HashMap<>();
        for (int i = 0; i < providers.length(); i++) {
            JSONObject p = providers.optJSONObject(i);
            if (p == null) continue;
            byId.put(p.optInt("provider_id", -1), p);
            byName.putIfAbsent(fold(p.optString("provider_name", "")), p);
        }
        for (Service s : services) {
            if (s.providerId >= 0) continue;
            for (String n : s.names) {
                JSONObject p = n.matches("\\d+") ? byId.get(Integer.parseInt(n)) : byName.get(fold(n));
                if (p != null) {
                    s.providerId = p.optInt("provider_id", -1);
                    s.providerName = p.optString("provider_name", n);
                    break;
                }
            }
        }
    }

    /**
     * What is included in one subscription in one country, most popular first. With an age group (the region's
     * labels in it joined with |, such as "A|7"), only titles with one of those labels in the region; TMDb leaves
     * out those without a label.
     */
    static String discoverPath(boolean tv, int providerId, String region, String language, int minVotes,
            List<Genre> chosen, double minRating, String ageGroup) {
        String with = withGenres(tv, chosen);
        String genres = with.isEmpty() ? "" : "&with_genres=" + with;
        String keywords = withKeywords(tv, chosen);
        if (!keywords.isEmpty()) genres += "&with_keywords=" + keywords;
        String rated = minRating > 0 ? "&vote_average.gte=" + minRating : "";
        String aged = ageGroup == null || ageGroup.isEmpty() ? ""
                : "&certification_country=" + region + "&certification=" + encode(ageGroup);
        return "/discover/" + (tv ? "tv" : "movie") + "?watch_region=" + region + "&with_watch_providers="
                + providerId + "&with_watch_monetization_types=flatrate&sort_by=popularity.desc&include_adult=false"
                + "&vote_count.gte=" + minVotes + rated + aged + genres + "&language=" + language + "&page=1";
    }

    /**
     * The titles with one of the labels in an age group ("A|7"); a title without a label is left out. All of them
     * when the group is empty.
     */
    static List<Title> forAge(List<Title> titles, String ageGroup) {
        if (ageGroup == null || ageGroup.isEmpty()) return titles;
        List<String> labels = java.util.Arrays.asList(ageGroup.split("\\|"));
        List<Title> out = new ArrayList<>();
        for (Title t : titles) {
            if (labels.contains(t.age)) out.add(t);
        }
        return out;
    }

    /** The ways a row can be ordered: as mixed (most popular first, the services taking turns), newest, best rated. */
    static final String POPULAR = "popular", NEWEST = "newest", RATING = "rating";
    static final String[] ORDERS = {POPULAR, NEWEST, RATING};

    /**
     * The row in another order, without asking any server: newest by release date (titles without one last), or
     * best rated (unrated last). Ties keep the popular order.
     */
    static List<Title> sorted(List<Title> titles, String order) {
        List<Title> out = new ArrayList<>(titles);
        if (order.equals(NEWEST)) out.sort((a, b) -> b.date.compareTo(a.date));
        else if (order.equals(RATING)) out.sort((a, b) -> Double.compare(b.rating, a.rating));
        return out;
    }

    /** The titles rated at least min; a title without a rating (DR gives none) is left out. */
    static List<Title> rated(List<Title> titles, double min) {
        List<Title> out = new ArrayList<>();
        for (Title t : titles) {
            if (t.rating >= min) out.add(t);
        }
        return out;
    }

    /** Where one title can be watched, in every country. */
    static String watchPath(Title t) {
        return "/" + (t.tv ? "tv" : "movie") + "/" + t.id + "/watch/providers";
    }

    /** What the detail page adds to a title: a series' seasons and episodes, a movie's runtime, and the first actors. */
    static final class Details {
        /** runtime is in minutes. */
        int seasons, episodes, runtime;
        final List<String> cast = new ArrayList<>();
        /** TMDb's person ids of the actors in cast, in the same order. */
        final List<Integer> castIds = new ArrayList<>();
        /** The YouTube id of the best trailer (see trailer), or "" when TMDb lists none. */
        String trailer = "";
        /** A series' next episode and its last one: the air date (2026-11-14, "" when unknown), season and number. */
        final Episode next = new Episode(), last = new Episode();
    }

    static final class Episode {
        String date = "";
        int season, number;

        static Episode parse(JSONObject json, Episode into) {
            if (json == null) return into;
            into.date = str(json, "air_date");
            into.season = json.optInt("season_number");
            into.number = json.optInt("episode_number");
            return into;
        }
    }

    /** A person's photo and biography and, with credits, every film and series they played in: one request. */
    static String personPath(int personId, String language, boolean credits) {
        return "/person/" + personId + (credits ? "?append_to_response=combined_credits&" : "?") + "language=" + language;
    }

    /** What an actor's page shows about them: photo (a full URL or ""), biography, birth and death. */
    static final class Person {
        String name = "", photo = "", bio = "", born = "", place = "", died = "";
        /** Their films and series (see parseCredits), before anyone checks where they stream. */
        final List<Title> credits = new ArrayList<>();
    }

    /** A person from /person/{id}, with their credits when combined_credits came along. Dates as TMDb gives them. */
    static Person parsePerson(JSONObject json, int minVotes) {
        Person p = new Person();
        p.name = str(json, "name");
        String photo = str(json, "profile_path");
        p.photo = photo.isEmpty() ? "" : TMDB_IMAGES + "w185" + photo;
        p.bio = str(json, "biography").replaceAll("\\s+", " ").trim();
        p.born = str(json, "birthday");
        p.place = str(json, "place_of_birth");
        p.died = str(json, "deathday");
        JSONObject credits = json.optJSONObject("combined_credits");
        if (credits != null) p.credits.addAll(parseCredits(credits, minVotes));
        return p;
    }

    /**
     * The films and series a person played in, from /person/{id}/combined_credits, most popular first. Talk shows,
     * news and appearances as themselves are left out, and so are titles with fewer than minVotes votes on TMDb,
     * like in the rows. Each title once.
     */
    static List<Title> parseCredits(JSONObject json, int minVotes) {
        List<JSONObject> cast = new ArrayList<>();
        JSONArray list = json.optJSONArray("cast");
        for (int i = 0; list != null && i < list.length(); i++) {
            JSONObject c = list.optJSONObject(i);
            if (c != null) cast.add(c);
        }
        Collections.sort(cast, (a, b) -> Double.compare(b.optDouble("popularity", 0), a.optDouble("popularity", 0)));
        List<Title> out = new ArrayList<>();
        Set<String> seen = new HashSet<>();
        for (JSONObject c : cast) {
            String type = str(c, "media_type");
            if (!type.equals("movie") && !type.equals("tv")) continue;
            if (c.optInt("vote_count", 0) < minVotes) continue;
            if (str(c, "character").toLowerCase(Locale.ROOT).matches(".*\\b(self|himself|herself|themselves)\\b.*")) continue;
            JSONArray genres = c.optJSONArray("genre_ids");
            boolean talk = false;
            for (int g = 0; genres != null && g < genres.length(); g++) {
                int id = genres.optInt(g);
                if (id == 10767 || id == 10763) talk = true;
            }
            if (talk || !seen.add(type + c.optInt("id"))) continue;
            JSONObject one = new JSONObject();
            try {
                one.put("results", new JSONArray().put(c));
            } catch (org.json.JSONException e) {
                continue;
            }
            out.addAll(parseDiscover(one, type.equals("tv")));
        }
        return out;
    }

    /**
     * A title's details, cast and videos in one request; a series' aggregate_credits counts the actors of every
     * season. Videos in the configured language, in English, and those without a language.
     */
    static String detailsPath(Title t, String language) {
        String lang = language.contains("-") ? language.substring(0, language.indexOf('-')) : language;
        return "/" + (t.tv ? "tv" : "movie") + "/" + t.id + "?append_to_response="
                + (t.tv ? "aggregate_credits" : "credits") + "%2Cvideos&include_video_language=" + lang
                + "%2Cen%2Cnull&language=" + language;
    }

    /**
     * The YouTube id of the trailer to show, from TMDb's videos: YouTube only; a Trailer before a Teaser; the
     * configured language before English before none; an official one before a fan upload. "" when none fits.
     */
    static String trailer(JSONObject json, String language) {
        JSONObject videos = json.optJSONObject("videos");
        JSONArray list = videos == null ? null : videos.optJSONArray("results");
        String lang = language.contains("-") ? language.substring(0, language.indexOf('-')) : language;
        String best = "";
        int bestScore = -1;
        for (int i = 0; list != null && i < list.length(); i++) {
            JSONObject v = list.optJSONObject(i);
            if (v == null || !"YouTube".equals(v.optString("site")) || v.optString("key", "").isEmpty()) continue;
            String type = v.optString("type");
            int score = type.equals("Trailer") ? 8 : type.equals("Teaser") ? 4 : -1;
            if (score < 0) continue;
            String l = v.optString("iso_639_1", "");
            score += l.equals(lang) ? 2 : l.equals("en") ? 1 : 0;
            if (v.optBoolean("official")) score += 1;
            if (score > bestScore) {
                bestScore = score;
                best = v.optString("key");
            }
        }
        return best;
    }

    static Details parseDetails(JSONObject json, boolean tv, int castMax) {
        Details d = new Details();
        if (tv) {
            d.seasons = json.optInt("number_of_seasons");
            d.episodes = json.optInt("number_of_episodes");
            Episode.parse(json.optJSONObject("next_episode_to_air"), d.next);
            Episode.parse(json.optJSONObject("last_episode_to_air"), d.last);
        } else {
            d.runtime = json.optInt("runtime");
        }
        JSONObject credits = json.optJSONObject(tv ? "aggregate_credits" : "credits");
        JSONArray cast = credits == null ? null : credits.optJSONArray("cast");
        for (int i = 0; cast != null && i < cast.length() && d.cast.size() < castMax; i++) {
            JSONObject p = cast.optJSONObject(i);
            String name = p == null ? "" : p.optString("name", "").trim();
            if (!name.isEmpty() && !d.cast.contains(name)) {
                d.cast.add(name);
                d.castIds.add(p.optInt("id", 0));
            }
        }
        return d;
    }

    static Details parseDetails(JSONObject json, boolean tv, int castMax, String language) {
        Details d = parseDetails(json, tv, castMax);
        d.trailer = trailer(json, language);
        return d;
    }

    /** The providers that include a title in a subscription in one country, from /{type}/{id}/watch/providers. */
    static Set<Integer> flatrate(JSONObject json, String region) {
        Set<Integer> out = new TreeSet<>();
        JSONObject results = json.optJSONObject("results");
        JSONObject here = results != null ? results.optJSONObject(region) : null;
        JSONArray list = here != null ? here.optJSONArray("flatrate") : null;
        if (list == null) return out;
        for (int i = 0; i < list.length(); i++) {
            JSONObject p = list.optJSONObject(i);
            if (p != null) out.add(p.optInt("provider_id", -1));
        }
        return out;
    }

    static String providersPath(boolean tv, String region, String language) {
        return "/watch/providers/" + (tv ? "tv" : "movie") + "?watch_region=" + region + "&language=" + language;
    }

    static List<Title> parseDiscover(JSONObject json, boolean tv) {
        List<Title> out = new ArrayList<>();
        JSONArray results = json.optJSONArray("results");
        if (results == null) return out;
        for (int i = 0; i < results.length(); i++) {
            JSONObject r = results.optJSONObject(i);
            if (r == null || r.optInt("id", 0) <= 0) continue;
            Title t = new Title();
            t.id = r.optInt("id");
            t.tv = tv;
            t.name = str(r, tv ? "name" : "title");
            String date = str(r, tv ? "first_air_date" : "release_date");
            t.year = date.length() >= 4 ? date.substring(0, 4) : "";
            t.date = date;
            t.overview = str(r, "overview");
            String poster = str(r, "poster_path"), backdrop = str(r, "backdrop_path");
            t.poster = poster.isEmpty() ? "" : TMDB_IMAGES + "w185" + poster;
            t.backdrop = backdrop.isEmpty() ? "" : TMDB_IMAGES + "w780" + backdrop;
            t.rating = r.optDouble("vote_average", 0);
            JSONArray genres = r.optJSONArray("genre_ids");
            for (int g = 0; genres != null && g < genres.length(); g++) t.genres.add(genres.optInt(g));
            if (!t.name.isEmpty()) out.add(t);
        }
        return out;
    }

    static final String TMDB_IMAGES = "https://image.tmdb.org/t/p/";
    static final String DRTV_API = "https://production.dr-massive.com/api";

    /** One of DRTV's lists, whole (they hold up to about 100 titles). */
    static String drtvListUrl(String listId) {
        return DRTV_API + "/lists/" + listId + "?page=1&page_size=100&device=web_browser&lang=da&sub=Anonymous";
    }

    /** Films (DR calls them programs) or series (shows and seasons) from a DRTV list. */
    static List<Title> parseDrtv(JSONObject json, boolean tv) {
        List<Title> out = new ArrayList<>();
        JSONArray items = json.optJSONArray("items");
        if (items == null) return out;
        for (int i = 0; i < items.length(); i++) {
            JSONObject r = items.optJSONObject(i);
            if (r == null) continue;
            String type = str(r, "type");
            boolean series = type.equals("show") || type.equals("season");
            boolean film = type.equals("program") || type.equals("movie");
            if (tv ? !series : !film) continue;
            Title t = new Title();
            t.tv = tv;
            t.name = str(r, "title");
            t.year = r.optInt("releaseYear", 0) > 0 ? String.valueOf(r.optInt("releaseYear")) : "";
            t.date = t.year;
            t.overview = str(r, "shortDescription");
            t.drPath = str(r, "path");
            t.age = drtvAge(r.optJSONObject("classification"));
            // Series carry categories ("dokumentar", "underholdning", "krimi"), films only keywords
            // ("editorialptaxsub_thriller/krimi").
            JSONArray categories = r.optJSONArray("categories");
            for (int c = 0; categories != null && c < categories.length(); c++) {
                t.tags.add(categories.optString(c, "").toLowerCase(Locale.ROOT));
            }
            JSONArray keywords = r.optJSONArray("keywords");
            for (int k = 0; keywords != null && k < keywords.length(); k++) {
                String w = keywords.optString(k, "").toLowerCase(Locale.ROOT);
                if (w.startsWith("editorialptax")) t.tags.add(w.substring(w.indexOf('_') + 1));
            }
            JSONObject images = r.optJSONObject("images");
            if (images != null) {
                t.poster = resize(str(images, "poster"), 184, 276);
                t.backdrop = resize(str(images, "wallpaper"), 960, 540);
            }
            if (!t.name.isEmpty() && t.drPath.startsWith("/")) out.add(t);
        }
        return out;
    }

    /**
     * DR's audience as one of Denmark's labels, so the Age button keeps DR titles too: Ramasjang (small children) is
     * for all, Ultra (8 to 12) is 7, and Voksen (DR's grown-up channels) is 15. Most series (shows) have none.
     */
    static String drtvAge(JSONObject classification) {
        String code = classification == null ? "" : str(classification, "code");
        switch (code) {
            case "DR-Ramasjang": return "A";
            case "DR-Ultra": return "7";
            case "DR-Voksen": return "15";
            default: return "";
        }
    }

    /** DR's image URLs carry the size to scale to; theirs is 1440x2160, far more than a tile needs. */
    static String resize(String url, int width, int height) {
        return url.replaceFirst("Width=\\d+&Height=\\d+", "Width=" + width + "&Height=" + height);
    }

    static final String VIAPLAY_API = "https://content.viaplay.dk/pcdash-dk";

    /** The first page of Viaplay's films or series, most popular first. */
    static String viaplayAllUrl(boolean tv) {
        return VIAPLAY_API + (tv ? "/serier/alle" : "/film/alle");
    }

    /** Viaplay's own genre page for a genre (from the filters its "all" page lists), or null when it has none. */
    static String viaplayGenreUrl(JSONObject allPage, Genre genre) {
        JSONObject links = allPage.optJSONObject("_links");
        JSONArray filters = links != null ? links.optJSONArray("viaplay:categoryFilters") : null;
        for (int i = 0; filters != null && i < filters.length(); i++) {
            JSONObject f = filters.optJSONObject(i);
            String href = f != null ? str(f, "href") : "";
            String slug = href.substring(href.lastIndexOf('/') + 1);
            if (href.startsWith(VIAPLAY_API) && genre.names(slug)) return href;
        }
        return null;
    }

    /** The product list on a Viaplay page: the first block of type "list" that has products. */
    private static JSONObject viaplayList(JSONObject page) {
        JSONObject embedded = page.optJSONObject("_embedded");
        JSONArray blocks = embedded != null ? embedded.optJSONArray("viaplay:blocks") : null;
        for (int i = 0; blocks != null && i < blocks.length(); i++) {
            JSONObject b = blocks.optJSONObject(i);
            if (b == null || !str(b, "type").equals("list")) continue;
            JSONObject e = b.optJSONObject("_embedded");
            if (e != null && e.optJSONArray("viaplay:products") != null) return b;
        }
        return null;
    }

    /** The next page of a Viaplay list, or null on the last one. */
    static String viaplayNext(JSONObject page) {
        JSONObject list = viaplayList(page);
        JSONObject links = list != null ? list.optJSONObject("_links") : null;
        JSONObject next = links != null ? links.optJSONObject("next") : null;
        String href = next != null ? str(next, "href") : "";
        return href.startsWith(VIAPLAY_API) ? href : null;
    }

    /**
     * Films or series from a Viaplay page, only those included in the subscription now (an "svod" window around
     * nowIso, an ISO 8601 UTC time); the rest are for rent or to buy.
     */
    static List<Title> parseViaplay(JSONObject page, boolean tv, String nowIso) {
        List<Title> out = new ArrayList<>();
        JSONObject list = viaplayList(page);
        JSONArray products = list != null ? list.optJSONObject("_embedded").optJSONArray("viaplay:products") : null;
        for (int i = 0; products != null && i < products.length(); i++) {
            JSONObject p = products.optJSONObject(i);
            if (p == null || !str(p, "type").equals(tv ? "series" : "movie")) continue;
            JSONObject system = p.optJSONObject("system");
            JSONObject availability = system != null ? system.optJSONObject("availability") : null;
            JSONObject svod = availability != null ? availability.optJSONObject("svod") : null;
            if (svod == null || str(svod, "start").compareTo(nowIso) > 0
                    || (!str(svod, "end").isEmpty() && str(svod, "end").compareTo(nowIso) < 0)) continue;
            JSONObject c = p.optJSONObject("content");
            if (c == null) continue;
            JSONObject series = c.optJSONObject("series");
            Title t = new Title();
            t.tv = tv;
            t.name = tv && series != null && !str(series, "title").isEmpty() ? str(series, "title") : str(c, "title");
            JSONObject production = c.optJSONObject("production");
            int year = production != null ? production.optInt("year", 0) : 0;
            t.year = year > 0 ? String.valueOf(year) : "";
            t.date = t.year;
            t.overview = !str(c, "synopsis").isEmpty() || series == null ? str(c, "synopsis") : str(series, "synopsis");
            // Viaplay's Danish age label; parentalRating is a British one.
            t.age = str(c, "localParentalRating");
            JSONObject imdb = c.optJSONObject("imdb");
            try {
                t.rating = imdb != null ? Double.parseDouble(str(imdb, "rating").replace(',', '.')) : 0;
            } catch (NumberFormatException e) {
                t.rating = 0;
            }
            JSONObject images = c.optJSONObject("images");
            if (images != null) {
                t.poster = viaplaySize(imageUrl(images, "boxart"), 184, 276);
                t.backdrop = viaplaySize(imageUrl(images, "landscape"), 960, 540);
            }
            JSONObject links = p.optJSONObject("_links");
            JSONArray genres = links != null ? links.optJSONArray("viaplay:genres") : null;
            for (int g = 0; genres != null && g < genres.length(); g++) {
                JSONObject gj = genres.optJSONObject(g);
                if (gj != null) t.tags.add(str(gj, "title").toLowerCase(Locale.ROOT));
            }
            String slug = str(p, "publicPath");
            if (!slug.isEmpty() && !slug.contains("/")) t.viaplayPath = (tv ? "/serier/" : "/film/") + slug;
            if (!t.name.isEmpty()) out.add(t);
        }
        return out;
    }

    private static String imageUrl(JSONObject images, String key) {
        JSONObject i = images.optJSONObject(key);
        return i != null ? str(i, "url") : "";
    }

    /** Viaplay's image URLs carry the size to scale to. */
    static String viaplaySize(String url, int width, int height) {
        return url.replaceFirst("width=\\d+&height=\\d+", "width=" + width + "&height=" + height);
    }

    static final String YOUSEE_API = "https://secure.yousee.tv/rest/movie";

    /**
     * One of YouSee Play's editorial rows, as its web app asks for it (unofficial API; needs the web app's x-api-key):
     * films from movieinfo, series from tvshow, by the row's collection id. packages is the onlypremiumsvod value the
     * web app sends for the household's subscription.
     */
    static String youseeRowUrl(boolean tv, String collectionId, String packages, int limit) {
        return YOUSEE_API + (tv ? "/tvshow" : "/movieinfo") + "?apiversion=2&collectionid=" + encode(collectionId)
                + (packages.isEmpty() ? "" : "&onlypremiumsvod=" + encode(packages)) + "&flavour=yousee&limit=" + limit;
    }

    /**
     * Films or series from a YouSee Play row, in YouSee's order. Rentals (tvod) are left out, and so are titles not
     * available at nowUnix (seconds): the YouSee app only shows a spinner for a rental that was not rented. The path
     * opens the title in the YouSee app: films by their id, series by theirs (a slug like "babylon-berlin-dr").
     */
    static List<Title> parseYousee(JSONObject json, boolean tv, long nowUnix) {
        List<Title> out = new ArrayList<>();
        JSONArray items = tv ? (json.optJSONArray("series") != null ? json.optJSONArray("series")
                : json.optJSONArray("tvshows")) : json.optJSONArray("movies");
        for (int i = 0; items != null && i < items.length(); i++) {
            JSONObject r = items.optJSONObject(i);
            if (r == null || r.optBoolean("tvod") || r.optBoolean("upcoming")) continue;
            long from = r.optLong("available_from_unix", 0), to = r.optLong("available_to_unix", 0);
            if ((from > 0 && from > nowUnix) || (to > 0 && to < nowUnix)) continue;
            String id = str(r, "id");
            if (id.isEmpty()) continue;
            Title t = new Title();
            t.tv = tv;
            t.name = !str(r, "title").isEmpty() ? str(r, "title") : str(r, "presentable_title");
            if (t.name.isEmpty()) t.name = str(r, "name");
            // "By Any Means [YouSee Premiere]": the bracket names the package, not the film.
            t.name = t.name.replaceFirst("\\s*\\[[^\\]]*\\]\\s*$", "");
            // IMDb's rating, as YouSee shows it: ratings [{"source":"imdb","rating":6.5,...}].
            JSONArray ratings = r.optJSONArray("ratings");
            for (int k = 0; ratings != null && k < ratings.length(); k++) {
                JSONObject rj = ratings.optJSONObject(k);
                if (rj != null && t.rating == 0 && "imdb".equalsIgnoreCase(str(rj, "source")))
                    t.rating = rj.optDouble("rating", 0);
            }
            String year = str(r, "year");
            if (year.isEmpty()) year = str(r, "production_year");
            t.year = year.matches("\\d{4}") ? year : "";
            String release = str(r, "release_date");
            t.date = release.length() >= 10 && release.startsWith(t.year) ? release.substring(0, 10) : t.year;
            for (String key : new String[] {"summary_medium", "summary_short", "summary_long", "description", "summary"}) {
                if (t.overview.isEmpty()) t.overview = str(r, key);
            }
            String age = str(r, "age_rating");
            // A series has no age, year or cover of its own: its seasons (packages) do. Age 0 is YouSee's "for all".
            JSONArray seasons = tv ? r.optJSONArray("packages") : null;
            boolean anyIncluded = seasons == null || seasons.length() == 0;
            JSONObject firstSeason = null;
            for (int s = 0; seasons != null && s < seasons.length(); s++) {
                JSONObject sj = seasons.optJSONObject(s);
                if (sj == null || sj.optBoolean("tvod")) continue;
                anyIncluded = true;
                if (firstSeason == null) firstSeason = sj;
                if (age.isEmpty() || age.equals("0")) age = str(sj, "age_rating");
            }
            if (!anyIncluded) continue;
            if (age.equals("0")) age = "A";
            if (age.matches("A|7|11|15")) t.age = age;
            if (t.year.isEmpty() && firstSeason != null && str(firstSeason, "year").matches("\\d{4}")) {
                t.year = str(firstSeason, "year");
                t.date = t.year;
            }
            JSONArray genres = r.optJSONArray("genres");
            for (int g = 0; genres != null && g < genres.length(); g++) {
                JSONObject gj = genres.optJSONObject(g);
                String word = gj != null ? (str(gj, "name").isEmpty() ? str(gj, "title") : str(gj, "name"))
                        : genres.optString(g, "");
                if (!word.isEmpty()) t.tags.add(word.toLowerCase(Locale.ROOT));
            }
            t.poster = youseePoster(r);
            if (t.poster.isEmpty() && firstSeason != null) t.poster = youseePoster(firstSeason);
            t.backdrop = str(r, "backdrop_secure");
            if (t.backdrop.isEmpty()) t.backdrop = https(str(r, "backdrop"));
            String wide = youseeWide(r);
            if (t.backdrop.isEmpty()) t.backdrop = wide;
            if (t.poster.isEmpty()) t.poster = wide;
            t.youseePath = (tv ? "/medie/serie/" : "/medie/film/") + encode(id);
            if (!t.name.isEmpty()) out.add(t);
        }
        return out;
    }

    /** A film's cover (254x365, close to a tile) or a series' artwork; https only, as Android blocks plain http. */
    private static String youseePoster(JSONObject r) {
        JSONObject covers = r.optJSONObject("covers");
        String prefix = str(r, "cover_prefix_secure");
        if (prefix.isEmpty()) prefix = https(str(r, "cover_prefix"));
        if (covers != null && !prefix.isEmpty()) {
            for (String size : new String[] {"xlarge", "big", "large", "maxi"}) {
                if (!str(covers, size).isEmpty()) return prefix + str(covers, size);
            }
        }
        JSONObject artwork = r.optJSONObject("artwork");
        if (artwork != null) {
            for (String size : new String[] {"large_secure", "medium_secure"}) {
                if (!str(artwork, size).isEmpty()) return str(artwork, size);
            }
        }
        return "";
    }

    /** A wide (16:9) picture, as YouSee's web app shows series. */
    private static String youseeWide(JSONObject r) {
        JSONObject wide = r.optJSONObject("images_sixteenbynine");
        String prefix = str(r, "imageprefix_secure");
        if (wide == null || prefix.isEmpty()) return "";
        for (String size : new String[] {"large", "xlarge", "xxlarge"}) {
            if (!str(wide, size).isEmpty()) return prefix + str(wide, size);
        }
        return "";
    }

    private static String https(String url) {
        return url.startsWith("http://") ? "https://" + url.substring(7) : url;
    }

    static final String MOTN_API = "https://api.movieofthenight.com/v4";

    /** A search for the title in the app, for the apps that take a search link; null for the others. */
    static String searchUrl(String pkg, String name) {
        String q = encode(name);
        switch (pkg) {
            case PRIME: return "https://app.primevideo.com/search?phrase=" + q;
            case HBO: return "https://play.hbomax.com/search/result?q=" + q;
            default: return null;
        }
    }

    /** Movie of the Night's id for a service whose title links it knows, or null. */
    static String motnService(String pkg) {
        switch (pkg) {
            case NETFLIX: return "netflix";
            case DISNEY: return "disney";
            case HBO: return "hbo";
            case PRIME: return "prime";
            case APPLE: return "apple";
            default: return null;
        }
    }

    /** Movie of the Night's entry for one title by its TMDb id, with where it streams in one country. */
    static String motnPath(Title t, String country) {
        return MOTN_API + "/shows/" + (t.tv ? "tv/" : "movie/") + t.id + "?country="
                + country.toLowerCase(Locale.ROOT) + "&series_granularity=show";
    }

    /** The title's page in each app that has it in the subscription in this country, by app package. */
    static Map<String, String> parseMotn(JSONObject json, String country) {
        Map<String, String> out = new HashMap<>();
        JSONObject options = json.optJSONObject("streamingOptions");
        JSONArray here = options != null ? options.optJSONArray(country.toLowerCase(Locale.ROOT)) : null;
        for (int i = 0; here != null && i < here.length(); i++) {
            JSONObject o = here.optJSONObject(i);
            JSONObject service = o != null ? o.optJSONObject("service") : null;
            if (service == null || !str(o, "type").equals("subscription")) continue;
            String link = str(o, "link");
            if (!link.startsWith("https://")) continue;
            for (String pkg : new String[] {NETFLIX, DISNEY, HBO, PRIME, APPLE}) {
                if (motnService(pkg).equals(str(service, "id"))) out.putIfAbsent(pkg, link);
            }
        }
        return out;
    }

    /** One SPARQL query for the Netflix and Disney+ ids of all these titles, by their TMDb ids. */
    static String wikidataQuery(List<Title> titles) {
        StringBuilder movies = new StringBuilder(), series = new StringBuilder();
        for (Title t : titles) {
            if (t.id > 0) (t.tv ? series : movies).append(" \"").append(t.id).append('"');
        }
        return "SELECT ?m ?t ?netflix ?disney WHERE { { VALUES ?m {" + movies + " } ?item wdt:P4947 ?m . "
                + "OPTIONAL { ?item wdt:P7595 ?disney } } UNION { VALUES ?t {" + series + " } ?item wdt:P4983 ?t . "
                + "OPTIONAL { ?item wdt:P7596 ?disney } } OPTIONAL { ?item wdt:P1874 ?netflix } }";
    }

    /** Sets netflixId and disneyId from the query's answer; the first id Wikidata gives wins. */
    static void applyWikidata(JSONObject json, List<Title> titles) {
        JSONObject results = json.optJSONObject("results");
        JSONArray rows = results != null ? results.optJSONArray("bindings") : null;
        if (rows == null) return;
        for (int i = 0; i < rows.length(); i++) {
            JSONObject b = rows.optJSONObject(i);
            if (b == null) continue;
            boolean tv = b.has("t");
            String id = value(b, tv ? "t" : "m");
            for (Title t : titles) {
                if (t.tv != tv || !String.valueOf(t.id).equals(id)) continue;
                if (t.netflixId.isEmpty()) t.netflixId = value(b, "netflix");
                if (t.disneyId.isEmpty()) t.disneyId = value(b, "disney");
            }
        }
    }

    private static String value(JSONObject binding, String key) {
        JSONObject v = binding.optJSONObject(key);
        return v != null ? v.optString("value", "").trim() : "";
    }

    /** "What We Do in the Shadows" -> "what-we-do-in-the-shadows", for Disney+ links. */
    static String slug(String name) {
        String s = name.toLowerCase(Locale.ROOT).replaceAll("[^a-z0-9]+", "-").replaceAll("^-|-$", "");
        return s.isEmpty() ? "title" : s;
    }

    /**
     * One row from each service's list: taken in turns, so every service shows near the start, and a title on
     * several services (even from different sources) appears once with all of them. A title that fails the check
     * for the service whose list it is on is left out for that service.
     */
    static List<Title> mix(List<List<Title>> lists, List<Service> services, int max, Check check) {
        List<Title> out = new ArrayList<>();
        int longest = 0;
        for (List<Title> l : lists) longest = Math.max(longest, l.size());
        for (int i = 0; i < longest; i++) {
            for (int s = 0; s < lists.size(); s++) {
                if (i >= lists.get(s).size()) continue;
                Title t = lists.get(s).get(i);
                Service service = services.get(s);
                Title known = null;
                for (Title o : out) {
                    if (o.sameAs(t)) {
                        known = o;
                        break;
                    }
                }
                if (known == null && out.size() >= max) continue;
                if (known != null && known.services.contains(service)) continue;
                if (!check.on(t, service)) continue;
                if (known != null) {
                    known.services.add(service);
                    known.absorb(t);
                } else {
                    t.services.add(service);
                    out.add(t);
                }
            }
        }
        return out;
    }

    /** For a URL's query: spaces as %20. */
    static String encode(String s) {
        try {
            return java.net.URLEncoder.encode(s, "UTF-8").replace("+", "%20");
        } catch (java.io.UnsupportedEncodingException e) {
            throw new IllegalStateException(e);
        }
    }

    /** JSON null comes back from optString as "null"; treat it as empty. */
    private static String str(JSONObject o, String key) {
        return o.isNull(key) ? "" : o.optString(key, "").trim();
    }
}
