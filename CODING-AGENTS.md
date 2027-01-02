# Writing RIFE2 applications with a coding agent

This guide is for coding agents, and for the people working with them, that write a web application with RIFE2. It covers how a RIFE2 application is put together and the rules that are easy to get wrong when you know other Java frameworks better. Each section links to the wiki page with the details, and [llms.txt](https://rife2.com/llms.txt) lists every page.

RIFE2 is a full-stack framework in plain Java. Routes, elements, templates, forms, validation and persistence are ordinary Java code, so the compiler checks them. There's no annotation scanning, no XML and no dependency injection container. An element gets its dependencies from a supplier that passes them to its constructor, from the site through `@ActiveSite`, or from properties through `@Property`, as [Dependency Injection](https://github.com/rife2/rife2/wiki/Dependency-Injection) shows.

## A project

A new project is created with [bld](https://github.com/rife2/bld):

```console
# creates the project hello in the directory app
bld create-rife2 hello app
```

The parts that matter:

- `src/main/java/hello/AppSite.java` is the site, with its routes and a `main` method that starts the embedded Jetty server.
- `src/main/resources/templates/` holds the templates. `c.template("hello")` loads `templates/hello.html`, the name is given without the extension and with dots or slashes for directories.
- `src/test/java/` holds the tests, which run the site without a server.
- `src/bld/java/hello/AppBuild.java` is the build, in plain Java.

The commands you'll use most:

```console
# compiles and starts the site on http://localhost:8080
./bld compile run
# runs the tests
./bld compile test
```

## Routes and elements

A site extends `Site`. Its routes are fields, or calls in `setup()`, and each route has an element that answers it:

```java
public class AppSite extends Site {
    Route hello = get("/hello", c -> c.print("Hello World"));
    Route form = getPost("/form", Form::new);

    public void setup() {
        before(new CsrfProtected());
    }

    public static void main(String[] args) {
        new Server().start(new AppSite());
    }
}
```

- A lambda is fine for a small element. An element class implements `Element` and its `process(Context c)` method, and it's created through a supplier like `Form::new`, which gives every request a new instance.
- Field annotations like `@Parameter` only work on element classes, not in lambdas. In a lambda, read `c.parameter("name")` and its typed variants.
- Keep a route in a field when something links to it. The field name is what `route:` template tags and `c.urlFor(route)` refer to.
- `group("/prefix", new Router() { ... })` groups routes, and `before(...)` and `after(...)` run elements around the routes of a router.
- RIFE2 calls an element's supplier once when the route is created, to inspect the element class. Don't put side effects in an element's constructor.
- A deployed site passes requests that end in one of the pass-through suffixes straight to the servlet container, so a route like `/robots.txt` never runs there, and `MockConversation` doesn't route it either. When a route's path info can end in such a suffix, like `/tags/node.js`, call `passThrough(PassThrough.AFTER_ROUTES)` in its router to have its routes tried first. Requests with any other suffix go through your routes, fallback included, before a static file is served. The defaults cover static file types like `.css`, `.js`, `.mjs`, `.wasm`, `.woff2`, `.webp` and `.webmanifest`, but not `.json`, `.xml` or `.pdf`, which routes often generate. Check `RifeConfig.engine().getPassThroughSuffixes()` when you add a route with a suffix.
- Static files are served from `Server.staticResourceBase`, without cache headers of their own. To have browsers fetch a file again after a new deployment, end its address with `?{{v context:paramRandom/}}` in a template. It gives `rnd=` followed by `Site.RND`, a random number that's new each time the application starts, so you don't need a version of your own.
- In path info mappings, `m.t("literal")` is matched as plain text, but the second argument of `m.p("name", regexp)` is a regular expression. Quote fixed strings with `Pattern.quote`, also each alternative of a list joined with `|`.
- With several mappings on one route, a request is matched against them in order, and `c.urlFor` builds its URL from the first mapping whose parameters are all given. List the mapping with the most parameters first, or a shorter one takes over the URLs of the longer one.

Details: [Routing](https://github.com/rife2/rife2/wiki/Routing), [Elements](https://github.com/rife2/rife2/wiki/Elements), [Field Annotations](https://github.com/rife2/rife2/wiki/Field-Annotations).

## Templates

Templates contain no logic. A template marks values and blocks, and the Java code fills the values and picks which blocks show.

**Pick the tag syntax by where the tag sits.** Between or inside elements, use the comment syntax, so the template stays valid HTML that a browser can preview:

```html
<!--v name/-->
<!--v name-->default content<!--/v-->
<!--b greeting-->Hello <!--v name/--><!--/b-->
```

Inside an attribute value, or inside a string literal in a script, use the curly syntax:

```html
<a href="{{v route:list/}}">List</a>
<script>const root = '{{v webapp:rootUrl/}}';</script>
```

Filling a template:

```java
var t = c.template("hello");
t.setValueEncoded("name", name);  // encodes for the template type, use it for any data
t.setBean(person);                // sets the values named after bean properties, encoded
t.setBlock("content", "greeting"); // puts the block greeting into the value content
c.print(t);
```

- `setValue` doesn't encode. Only use it for markup you built yourself. Anything that comes from a user, a database or a file goes through `setValueEncoded` or `setBean`.
- A value that's never set renders its own tag in the output, on purpose, so that missing data shows up instead of disappearing. Give a value default content, `<!--v name--><!--/v-->`, when it may legitimately stay empty.
- `route:` tags are filled by the engine. `{{v route:list/}}` is the URL of the route in the field `list`, `{{v route:action:/}}` and `<!--v route:inputs:/-->` make a form submit to the current route. The field is looked up in the router of the route that's processing the request, so in a group, use `^field` for a field of the parent router.
- `<!--v route:inputs:/-->` also adds the CSRF token when `CsrfProtected` guards the route.
- Setting a value that the template doesn't have, with `setValue`, `setValueEncoded` or `setBlock`, throws `ValueUnknownException`, so a typo in an id fails right away. When one method fills several templates, check `t.hasValueId("id")` first.

Details: [Bidirectional Templates](https://github.com/rife2/rife2/wiki/Bidirectional-Templates), [Filtered Template Tags](https://github.com/rife2/rife2/wiki/Filtered-Template-Tags).

## Forms, beans and validation

```java
var person = c.parametersBean(Person.class);
if (((Validated) person).validate()) {
    // store it
} else {
    c.generateForm(t, person);  // or show the errors yourself
}
```

- Constraints go in `activateMetaData()`, either in the bean itself when it extends `MetaData`, or in a sibling class named after the bean with a `MetaData` suffix, `PersonMetaData extends MetaData`, which keeps the bean a plain class. RIFE2 merges a sibling class into the bean through bytecode instrumentation, which needs the RIFE2 agent or classes instrumented ahead of time. Without it, casting the bean to `Validated` fails.
- `parametersBean` skips properties constrained with `editable(false)`, such as a generated `id`, even when the request sends them. Read such a value yourself with `c.parameterInt("id")`.
- `parametersBean` records conversion errors on the bean, and `validate()` keeps them, so a field that couldn't be converted shows up as invalid.
- Protect forms with `before(new CsrfProtected())` and `<!--v route:inputs:/-->` in the form.

Details: [Constraints](https://github.com/rife2/rife2/wiki/Constraints), [Metadata Merging](https://github.com/rife2/rife2/wiki/Metadata-Merging), [Validation](https://github.com/rife2/rife2/wiki/Validation), [CSRF Protection](https://github.com/rife2/rife2/wiki/CSRF-Protection).

## Databases

```java
var datasource = new Datasource("org.h2.Driver", "jdbc:h2:./embedded_dbs/h2/app", "sa", "", 5);
var people = GenericQueryManagerFactory.instance(datasource, Person.class);
people.install();          // creates the table from the bean and its constraints
var id = people.save(person);
var restored = people.restore(id);
```

- The generic query manager doesn't quote table and column names, so a property named after a reserved word of the database, like `value` on H2 2.x, fails when the table is installed. Rename the property, or for H2 add `;NON_KEYWORDS=VALUE` to the JDBC URL.
- For your own SQL, build it with the query builders and run it through `DbQueryManager`, which closes statements and connections for you.
- `inTransaction` commits when the code returns, and rolls back when it throws. A `RuntimeException` is thrown again after the rollback.

Details: [Datasources](https://github.com/rife2/rife2/wiki/Datasources), [Generic Query Manager](https://github.com/rife2/rife2/wiki/Generic-Query-Manager), [Transactions](https://github.com/rife2/rife2/wiki/Transactions), [Database Migrations](https://github.com/rife2/rife2/wiki/Database-Migrations).

## Properties

Properties come in layers: environment variables, the file named by `RIFE2_PROPERTIES_FILE`, JVM system properties, the site and each router. A lookup returns the value of the nearest layer that has the name.

- Reading a string or checking for a value treats an empty value as not set, since an empty environment variable or `-Dname=` usually means "not configured". `properties().getValueString(name, defaultValue)` returns the default, `properties().hasValue(name)` and `c.hasProperty(name)` return `false`, and an `@Property` field keeps its initial value.
- `properties().getValue(name)`, `c.property(name)` and `properties().contains(name)` see what's stored, so an empty string comes back as an empty string and the name counts as present.
- An empty value in a nearer layer still hides a value in a farther one. `getValueString` then returns the default, not the farther value.
- A `property:` template tag shows what's stored, like the other filtered tags, so an empty property renders as nothing. The tag's default content only shows when the property isn't there at all.

Pick one way to read a setting and use it everywhere, so the same property doesn't mean two things. Details: [Hierarchical Properties](https://github.com/rife2/rife2/wiki/Hierarchical-Properties).

## Configuration

`RifeConfig` is one configuration for the whole JVM, not one per site. Settings made in a site's `setup()`, like `RifeConfig.engine().setProxyRootUrl(...)` or `setPassThroughSuffixes(...)`, stay in place for every site and test that runs after it in the same JVM. In tests that change them, or that run a site that does, save the configuration and restore it afterwards:

```java
try (var saved = RifeConfig.instance().save()) {
    var m = new MockConversation(new AppSite());
    // ...
}
```

`RifeConfig.instance().withSaved(() -> ...)` does the same for a lambda, and for a whole test class, call `save()` in `@BeforeEach` and `close()` in `@AfterEach`. Tests that run in parallel in the same JVM still share the configuration.

## Continuations

An element can print a page, call `c.pause()`, and continue from that point when the next request for that page comes in. This needs the RIFE2 agent: in bld, call `useRife2Agent(version)` in the build. Only the `process(Context)` method of an element is instrumented, so `pause()` doesn't work in a method that `process` calls.

Details: [Continuations](https://github.com/rife2/rife2/wiki/Continuations).

## Tests

A site is tested without a server through `MockConversation`, which follows links and submits forms like a browser:

```java
var m = new MockConversation(new AppSite());
var response = m.doRequest("/form").getParsedHtml()
    .getFormWithName("hello").parameter("name", "John").submit();
assertEquals("Hello John", response.getParsedHtml().getDocument().body()
    .getElementById("greeting").text());
```

- `response.getTemplate()` gives you the template that was printed, so you can check its values instead of parsing HTML.
- To run a site inside your own application, use `SiteRunner` instead. It's also what a native app uses.
- `MockConversation` builds absolute URLs from its own scheme, host and port, and doesn't apply `RifeConfig.engine().getProxyRootUrl()` the way a deployed site does.

## MCP servers and tokens

An `McpServer` offers tools to AI models, at a route of the site with `McpElement` or as a separate program with `McpStdio`:

```java
final McpServer mcp = new McpServer("shop", "1.0")
    .tool("find_products", t -> t
        .description("Lists the products whose name contains a text")
        .input(Json.parseObject("""
            {"type": "object", "required": ["text"], "additionalProperties": false,
             "properties": {"text": {"type": "string", "minLength": 1}}}"""))
        .readOnly(true)
        .handler(call -> McpResult.json(Map.of("products", products.find(call.arguments().getString("text"))))));

public void setup() {
    group(new Router() {
        public void setup() {
            before(new TokenAuthenticated(auth, tokens));
            route("/mcp", new McpElement(mcp));
        }
    });
}
```

- `McpElement` doesn't check who's calling. Without `TokenAuthenticated` in front, everybody who can reach the site can use the tools.
- Neither element can be behind `Authenticated` or `CsrfProtected`. When `CsrfProtected` is in front of the whole site, use a subclass that skips the route.
- The arguments are checked against the schema, whose keywords are limited: `$ref`, `$defs` and `allOf` are refused when the tool is added. `default` isn't filled in.
- Throw an `McpToolException` for what the model can solve, its message is what the model reads. Any other exception is logged, and the client only gets "Internal error".
- In a handler, `auth.identityAttribute(McpElement.context(call))` is the user. The context is `null` with `McpStdio` and `server.answer(...)`.
- `call.progress(...)` is also how a client that left is noticed, so call it regularly in long work, and stop when `call.isCancelled()`.
- `tokens.install()` creates the table of `DatabaseTokens` once. `createToken` is the only moment that a token can be shown.
- Test tools with `server.answer(json)`, and those that need a user with `MockConversation`, which needs the headers `Content-Type`, `MCP-Protocol-Version` and `Authorization`.

A complete one with tokens: [HelloMcp.java](https://github.com/rife2/rife2/blob/main/examples/main/java/rife/examples/HelloMcp.java). Details: [MCP Server](https://github.com/rife2/rife2/wiki/MCP-Server), [Tokens for programs](https://github.com/rife2/rife2/wiki/Protected-Routes#tokens-for-programs).

## Native images and apps

A GraalVM native image only contains the elements and precompiled templates that its reachability metadata lists. The tracing agent records what the routes it visits use, so an element or a template that's only reached through a second site, or picked by a name built at run time, has to be added by hand: the template class both as a type and as the resource `rife/template/<type>/<name>.class`. A missing one only fails in the native image, so keep a test that compares the elements and template names your code uses with the metadata. Details: [GraalVM Native Image](https://github.com/rife2/rife2/wiki/GraalVM-Native-Image).

## bld

- A new build of the same `-SNAPSHOT` dependency needs `./bld download purge`, since `download` only notices a changed declaration.
- The bld wrapper doesn't check for a new build of a `-SNAPSHOT` extension. Remove `lib/bld/bld.cache` to have it fetched again.

Details: [Out-of-container Testing](https://github.com/rife2/rife2/wiki/Out-of-container-Testing), [Site Runner](https://github.com/rife2/rife2/wiki/Site-Runner).

## Where to look

- The [examples](https://github.com/rife2/rife2/tree/main/examples/main), each a complete site of a few dozen lines with a test in [HelloTest.java](https://github.com/rife2/rife2/blob/main/examples/test/java/rife/examples/HelloTest.java).
- The [javadocs](https://rife2.github.io/rife2/), for every class and method.
- [llms.txt](https://rife2.com/llms.txt), for every wiki page with a line about what it covers.
