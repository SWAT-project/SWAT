# Vul4J deployability matrix

One row per Vul4J entry; see section 2 of the [report](../README.md#2-deployability-matrix) for the setup and the counts. (a) and (b) give vulnerable/fixed outcomes: `F` the PoV fails (the vulnerability
shows), `P` it passes, `crash` no test result, `-` not run. "SWAT errors" are distinct internal
error kinds in the (b) and (c) logs, or `JUnit timeout` when the PoV's own timeout fired. (c)
"tr/sym/ctx/prec": traces (one per call of the symbolic method) / branches whose constraint mentions
the input / traces with context loss / traces with precision loss. Slowdown: the (b) vulnerable run
against the (a) vulnerable run.

| ID | CVE | CWE | project | build | (a) JDK17 vuln/fixed | workaround | (b) agent vuln/fixed | slowdown | traced branches (b) | SWAT errors | (c) symbolic method | (c) vuln tr/sym/ctx/prec | (c) fixed tr/sym/ctx/prec | context loss in |
|---|---|---|---|---|---|---|---|---|---|---|---|---|---|---|
| 1 | CVE-2017-18349 | CWE-20 | alibaba/fastjson | ok | F/P |  | F/P | 18.0 | 6709 | MethodTooLarge, liftValue(T[]) missing | JSON.parseObject | 1/0/1/0 | 1/0/1/0 | de/uzl/its/swat/common/FreshCopy.ofString |
| 2 | CVE-2017-5662 | CWE-611 | apache/batik | FAIL | -/- |  | -/- |  |  | - |  |  |  |  |
| 3 | CVE-2015-0263 | Not Mapping | apache/camel | ok | F/P | JAXB jars on the classpath (JDK 17 has no javax.xml.bind) | F/P | 3.7 | 4640 | - | n/a: input is an XML document (StreamSource/Exchange body: Object) |  |  |  |
| 4 | CVE-2015-0264 | Not Mapping | apache/camel | ok | F/P |  | F/F | 3.6 |  | VALUE FETCH: shadow address mismatch |  |  |  |  |
| 5 | APACHE-COMMONS-001 | Not Mapping | apache/commons-compress | ok | F/P |  | F/P | 1865.1 | 991 | - | n/a: input is an archive (File/stream); entry name only reachable through a harness |  |  |  |
| 6 | CVE-2018-1324 | CWE-835 | apache/commons-compress | ok | F/P |  | F/F | 1.0 | 75530 | JUnit timeout |  |  |  |  |
| 7 | CVE-2018-11771 | CWE-835 | apache/commons-compress | ok | F/P |  | F/P | 108.4 | 701 | - |  |  |  |  |
| 8 | CVE-2019-12402 | CWE-835 | apache/commons-compress | ok | F/P |  | F/P | 1.0 |  | JUnit timeout | NioZipEncoding.encode | 1/0/1/0 | 1/0/1/0 | java/nio/CharBuffer.wrap |
| 9 | CVE-2020-1953 | Not Mapping | apache/commons-configuration | ok | F/P |  | F/P | 3.1 | 1 | - | n/a: input is a YAML stream (Reader/InputStream) |  |  |  |
| 10 | CVE-2013-2186 | CWE-20 | apache/commons-fileupload | ok | F/P |  | F/P | 4.5 | 53 | - | n/a: input is a java.io.File repository inside a serialized object |  |  |  |
| 11 | CVE-2014-0050 | CWE-264 | apache/commons-fileupload | ok | F/P |  | F/P | 4.2 | 18 | SWAT method added to an interface (ClassFormatError), VALUE FETCH: shadow address mismatch | MultipartStream.<init> | 0 traces | 0 traces |  |
| 12 | CVE-2018-17202 | CWE-835 | apache/commons-imaging | ok | F/P |  | F/P | 2.9 | 4 | - |  |  |  |  |
| 13 | CVE-2018-17201 | CWE-835 | apache/commons-imaging | ok | F/P |  | F/F | 1.1 | 275 | JUnit timeout, MULTIANEWARRAY | n/a: input is an image file (InputStream) |  |  |  |
| 14 | CVE-2021-29425 | CWE-20 | apache/commons-io | ok | F/P |  | F/P | 4.6 | 472 | MethodTooLarge | FilenameUtils.getPrefixLength | 183/2010/0/0 | 187/2372/36/0 | java/lang/String.split, java/util/regex/Pattern.matcher |
| 15 | CVE-2016-8739 | CWE-611 | apache/cxf | ok | F/P | 22 --add-opens + JAXB jars | F/P | 1.7 | 32 | - |  |  |  |  |
| 16 | CVE-2015-5253 | CWE-264 | apache/cxf | ok | F/P |  | F/P | 0.8 | 207 | - |  |  |  |  |
| 17 | HTTPCLIENT-1803 | Not Mapping | apache/httpcomponents-client | ok | F/P |  | F/P | 4.9 | 47 | - | URIBuilder.normalizePath | 1/3/0/0 | 1/4/0/0 |  |
| 18 | CVE-2019-0225 | CWE-22 | apache/jspwiki | ok | F/P |  | crash/crash |  | 6382 | UNPACK_INVOKE_PARAMETER, unrecoverable | n/a: input is an HttpServletRequest (mock object) |  |  |  |
| 19 | PDFBOX-3341 | Not Mapping | apache/pdfbox | ok | F/P | reactor build fails in the preflight module (download from a dead URL); pdfbox module built | timeout/- |  |  | MethodTooLarge, VALUE FETCH: shadow address mismatch |  |  |  |  |
| 20 | CVE-2018-11797 | Not Mapping | apache/pdfbox | ok | F/P |  | F/P | 1281.7 | 65506 | MethodTooLarge | n/a: input is a PDF file |  |  |  |
| 21 | CVE-2014-8152 | CWE-254 | apache/santuario-java | ok | F/P | JAXB jars on the classpath (JDK 17 has no javax.xml.bind) | F/P | 61.4 | 27036 | - | n/a: input is a signed XML document (stream) |  |  |  |
| 22 | CVE-2016-6802 | CWE-284 | apache/shiro | ok | F/F |  | F/F | 1.4 |  | - | n/a: input is an HttpServletRequest (EasyMock) |  |  |  |
| 23 | CVE-2016-5394 | CWE-79 | apache/sling | ok | F/P | 22 --add-opens + JAXB jars | F/P | 1.6 | 44 | - | XSSAPIImpl.encodeForJSString | 6/0/5/0 | 10/0/9/3 | org/owasp/encoder/Encode.forJavaScript, org/owasp/encoder/Encode.forJavaScriptSource |
| 24 | CVE-2016-6798 | CWE-611 | apache/sling | ok | F/P | 22 --add-opens + JAXB jars | F/P | 1.8 | 133 | - | XSSAPIImpl.getValidXML | 11/16/10/0 | 11/15/10/0 | de/uzl/its/swat/common/FreshCopy.ofString, java/io/StringReader.<init> |
| 25 | CVE-2017-15717 | CWE-79 | apache/sling-org-apache-sling-xss | ok | F/P | 11 --add-opens (PowerMock on JDK 17) | F/F | 1.8 | 334 | StringBuilder mismatch, VALUE FETCH: shadow address mismatch, empty operand stack | XSSAPIImpl.getValidHref | 2/0/2/0 | 26/96/24/22 | java/lang/String.toLowerCase, java/net/URLDecoder.decode, java/util/regex/Pattern.matcher, org/apache/commons/lang3/StringEscapeUtils.unescapeXml |
| 26 | CVE-2016-4465 | CWE-20 | apache/struts | ok | F/P |  | F/P | 1.1 | 2 | - | n/a: validated value is an Object field read through OGNL; check is a JDK regex |  |  |  |
| 27 | CVE-2014-0112 | CWE-264 | apache/struts | ok | F/P | (b) vuln killed after 20 min: VALUE FETCH assertion on FutureTask in a loop wrote 2x35 GB of error log | crash/- |  |  | - |  |  |  |  |
| 28 | CVE-2014-0113 | CWE-264 | apache/struts | ok | F/P |  | F/P | 1.3 | 97 | - |  |  |  |  |
| 29 | CVE-2014-0116 | CWE-264 | apache/struts | ok | crash/crash | dataset lists failing module xwork-core, but the PoV class is in core; not run | crash/crash |  |  | - |  |  |  |  |
| 30 | CVE-2016-8738 | CWE-20 | apache/struts | ok | F/P |  | F/P | 1.5 | 51 | - |  |  |  |  |
| 31 | CVE-2016-4436 | Not Mapping | apache/struts | ok | F/P |  | F/P | 6.0 | 389 | - | DefaultActionMapper.cleanupActionName | 2/2/1/1 | 7/7/3/0 | java/lang/StringBuilder.append, java/util/regex/Pattern.split |
| 32 | CVE-2015-1831 | Not Mapping | apache/struts | ok | F/P |  | F/P | 4.4 | 134 | - | DefaultExcludedPatternsChecker.isExcluded | 5/0/5/0 | 6/0/6/0 | java/util/regex/Pattern.matcher |
| 33 | CVE-2016-3081 | CWE-77 | apache/struts | ok | F/P |  | F/P | 2.2 | 20 | SWAT method added to an interface (ClassFormatError) | OgnlUtil.compileAndExecute | 0 traces | 0 traces |  |
| 34 | CVE-2016-2162 | CWE-79 | apache/struts | ok | F/P |  | F/P | 1.5 | 22 | - |  |  |  |  |
| 35 | CVE-2014-7809 | CWE-352 | apache/struts | ok | F/P |  | F/P | 2.8 | 1 | - |  |  |  |  |
| 36 | CVE-2018-8017 | CWE-835 | apache/tika | ok | F/P |  | F/F | 1.0 | 9 | JUnit timeout | IptcAnpaParser.parseBody | 1/995/0/0 | 1/310/0/0 |  |
| 37 | CVE-2015-8581 | CWE-502 | apache/tomee | ok | F/P |  | F/P | 3.8 | 19 | - |  |  |  |  |
| 38 | CVE-2014-4172 | CWE-74 | apereo/java-cas-client | ok | F/P |  | F/P | 4.3 | 12 | - | AbstractUrlBasedTicketValidator.constructValidationUrl | 1/0/1/0 | 1/0/1/0 | java/net/URLEncoder.encode |
| 39 | CVE-2018-1192 | CWE-200 | cloudfoundry/uaa | ok | F/F |  | F/F | 1.4 | 1 | - |  |  |  |  |
| 40 | CVE-2019-3775 | CWE-287 | cloudfoundry/uaa | ok | F/F |  | F/F | 0.5 |  | - |  |  |  |  |
| 41 | CVE-2018-1002200 | CWE-22 | codehaus-plexus/plexus-archiver | ok | F/P |  | F/P | 2.5 | 30 | - | AbstractUnArchiver.extractFile | 2/4/2/0 | 2/2/2/0 | java/lang/RuntimeException.<init>, org/codehaus/plexus/components/io/attributes/AttributeUtils.chmod, org/codehaus/plexus/util/FileUtils.resolveFile |
| 42 | CVE-2017-1000487 | CWE-78 | codehaus-plexus/plexus-utils | ok | F/P |  | F/P | 6.4 | 669 | String[] input not encodable | Shell.getRawCommandLine | 0 traces | 0 traces |  |
| 43 | CVE-2018-20227 | CWE-22 | eclipse/rdf4j | ok | F/P |  | F/P | 4.5 | 13 | - | n/a: input is a ZipFile/ZipEntry (objects); harness needed |  |  |  |
| 44 | CVE-2013-5960 | CWE-310 | ESAPI/esapi-java-legacy | ok | F/P |  | F/P | 11.2 | 325 | MethodTooLarge | PercentCodec.encodeCharacter | 79/0/79/0 | 79/246/0/0 | java/lang/String.getBytes, java/lang/String.toUpperCase, java/util/Set.contains |
| 45 | CVE-2018-1000854 | CWE-74 | esigate/esigate | ok | F/P |  | F/P | 2.3 | 20 | - | n/a: input is an XSLT template stream |  |  |  |
| 46 | CVE-2016-3720 | Not Mapping | FasterXML/jackson-dataformat-xml | ok | F/P |  | F/P | 2.5 | 24 | - | XmlFactory.createParser | 1/0/1/0 | 1/0/1/0 | java/io/StringReader.<init> |
| 47 | CVE-2016-7051 | CWE-611 | FasterXML/jackson-dataformat-xml | ok | F/P |  | F/P | 2.8 | 17 | - | XmlFactory.createParser | 1/0/1/0 | 1/0/1/0 | java/io/StringReader.<init> |
| 48 | CVE-2018-1000531 | CWE-20 | inversoft/prime-jwt | ok | F/P |  | F/P | 2.3 | 13 | liftValue(T[]) missing | JWTDecoder.decode | 1/0/0/0 | 1/0/0/0 |  |
| 49 | CVE-2018-1000125 | CWE-20 | inversoft/prime-jwt | ok | F/P |  | F/P | 2.2 | 12 | liftValue(T[]) missing | JWTDecoder.decode | 1/0/0/0 | 1/0/0/0 |  |
| 50 | CVE-2013-4378 | CWE-79 | javamelody/javamelody | ok | F/P |  | F/P | 3.3 | 229 | JSR/RET | HtmlSessionInformationsReport.writeSession | 1/1/0/0 | 1/1/0/0 |  |
| 51 | CVE-2018-1000054 | CWE-918 | jenkinsci/ccm-plugin | ok | F/F |  | F/F | 0.7 |  | - |  |  |  |  |
| 52 | CVE-2018-1000865 | CWE-269 | jenkinsci/groovy-sandbox | ok | F/P | 22 --add-opens + JAXB jars | F/P | 1.8 |  | - |  |  |  |  |
| 53 | CVE-2018-1999044 | CWE-835 | jenkinsci/jenkins | ok | F/P |  | F/F | 1.1 | 283 | JUnit timeout |  |  |  |  |
| 54 | CVE-2017-1000355 | CWE-502 | jenkinsci/jenkins | ok | F/P | 22 --add-opens + JAXB jars | F/F | 1.2 | 1 | VALUE FETCH: shadow address mismatch |  |  |  |  |
| 55 | CVE-2018-1000864 | CWE-835 | jenkinsci/jenkins | ok | F/P |  | F/F | 1.3 |  | JUnit timeout |  |  |  |  |
| 56 | CVE-2018-1000056 | CWE-918 | jenkinsci/junit-plugin | ok | F/P | 22 --add-opens + JAXB jars | F/P | 0.8 |  | - |  |  |  |  |
| 57 | CVE-2018-1000089 | CWE-532 | jenkinsci/pipeline-build-step-plugin | ok | F/F |  | F/F | 0.7 |  | - |  |  |  |  |
| 58 | CVE-2018-1000111 | CWE-863 | jenkinsci/subversion-plugin | ok | F/P | 22 --add-opens + JAXB jars | F/P | 0.6 |  | - |  |  |  |  |
| 59 | CVE-2015-6748 | CWE-79 | jhy/jsoup | ok | F/P |  | F/P | 407.6 | 8538 | - | Jsoup.parse | 1/336/1/0 | 1/342/1/0 | java/lang/String.toLowerCase, java/util/Arrays.binarySearch, java/util/Arrays.sort, java/util/Map.get |
| 60 | CVE-2016-10006 | CWE-79 | nahsra/antisamy | ok | F/P |  | F/P | 3.3 | 174 | - | AntiSamy.scan | 2/7/2/0 | 2/7/2/0 | java/io/StringReader.<init>, java/util/regex/Matcher.reset |
| 61 | CVE-2018-1000820 | CWE-611 | neo4j-contrib/neo4j-apoc-procedures | ok | crash/crash | built; Gradle test classpath step failed (wrapper/init-script incompatibility), not run | crash/crash |  |  | - |  |  |  |  |
| 62 | CVE-2018-18389 | CWE-287 | neo4j/neo4j | ok | -/- | built at the very end (764 s), not run | -/- |  |  | - |  |  |  |  |
| 63 | CVE-2018-1000615 | Not Mapping | opennetworkinglab/onos | ok | F/P | built at the very end (676 s) | F/P | 3.8 |  | - | VersionUtil.versionCompare | 1/0/1/0 | 10/0/8/0 | java/lang/String.split |
| 64 | CVE-2018-20157 | CWE-611 | OpenRefine/OpenRefine | ok | crash/crash | OpenRefine's build (./refine, ant) does not give a Maven test classpath with TestNG; not run | crash/crash |  |  | - | n/a: input is an XML stream |  |  |  |
| 65 | CVE-2018-19859 | CWE-22 | OpenRefine/OpenRefine | ok | crash/crash | as 64 | crash/crash |  |  | - |  |  |  |  |
| 66 | CVE-2020-1695 | CWE-20 | resteasy/Resteasy | ok | -/- | built (vuln build 2011 s); the unit-tests module test classpath could not be resolved (arquillian-utils 4.6.0-SNAPSHOT descriptor), not run | -/- |  |  | - | MediaTypeHeaderDelegate.parse |  |  |  |
| 67 | CVE-2018-1274 | CWE-770 | spring-projects/spring-data-commons | ok | F/P |  | F/P | 34.5 | 20538 | - | PropertyPath.from | 1/0/1/0 | 1/0/1/0 | de/uzl/its/swat/common/FreshCopy.ofString, java/util/regex/Pattern.matcher, org/springframework/util/Assert.hasText |
| 68 | CVE-2017-8046 | CWE-20 | spring-projects/spring-data-rest | ok | F/P |  | F/P | 1.7 | 24 | - | n/a: path is a field of a PatchOperation object, evaluated by SpEL |  |  |  |
| 69 | CVE-2016-9878 | CWE-22 | spring-projects/spring-framework | ok | F/P |  | F/P | 1.4 | 8 | - |  |  |  |  |
| 70 | CVE-2018-15756 | Not Mapping | spring-projects/spring-framework | ok | F/P |  | F/P | 29.5 | 1614 | - | HttpRange.parseRanges | 4/8/4/0 | 4/8/4/0 | org/springframework/util/StringUtils.hasLength, org/springframework/util/StringUtils.tokenizeToStringArray |
| 71 | CVE-2018-1272 | Not Mapping | spring-projects/spring-framework | ok | F/P |  | F/P | 10.4 | 1452 | - | n/a: weak randomness (Random vs SecureRandom), no input |  |  |  |
| 72 | CVE-2018-15801 | CWE-345 | spring-projects/spring-security | ok | -/- | built after applying Vul4J all.patch; Gradle test classpath not resolved (asciidoctor plugin in docs project), not run | -/- |  |  | - |  |  |  |  |
| 73 | CVE-2019-11272 | CWE-522 | spring-projects/spring-security | ok | F/P |  | F/P | 3.9 | 37 | - | PlaintextPasswordEncoder.isPasswordValid | 1/0/1/0 | 1/0/0/0 | java/nio/CharBuffer.wrap |
| 74 | CVE-2019-3795 | CWE-332 | spring-projects/spring-security | ok | F/P |  | F/P | 16.7 | 2 | - |  |  |  |  |
| 75 | CVE-2016-4977 | CWE-19 | spring-projects/spring-security-oauth | ok | F/P |  | F/P | 2.6 | 1 | - | n/a: template is a constructor argument, rendered from a Map by SpEL |  |  |  |
| 76 | CVE-2018-1000850 | CWE-22 | square/retrofit | ok | F/P |  | F/P | 5.1 | 113 | - | RequestBuilder.addPathParam | 3/35/0/3 | 35/959/35/35 | java/lang/IllegalArgumentException.<init>, java/util/regex/Pattern.matcher, okio/Buffer.writeByte, okio/Buffer.writeUtf8 |
| 77 | CVE-2017-1000207 | CWE-502 | swagger-api/swagger-parser | ok | F/P |  | F/P | 2.8 | 229 | - | DeserializationUtils.readYamlTree | 1/0/1/0 | 1/0/1/0 | org/yaml/snakeyaml/Yaml.load |
| 78 | CVE-2019-10173 | CWE-502 | x-stream/xstream | ok | F/P | 22 --add-opens (XStream reflection on JDK 17) | crash/crash |  | 5196 | UNPACK_INVOKE_PARAMETER, unrecoverable | XStream.fromXML | 1/0/1/0 | 1/0/1/0 | java/io/StringReader.<init> |
| 79 | CVE-2018-1002201 | CWE-22 | zeroturnaround/zt-zip | ok | F/P |  | F/P | 18.9 | 155 | - | n/a: input is a zip file; entry names only through a harness |  |  |  |
