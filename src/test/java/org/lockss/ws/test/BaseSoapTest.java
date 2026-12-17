/*

Copyright (c) 2000-2022, Board of Trustees of Leland Stanford Jr. University

Redistribution and use in source and binary forms, with or without
modification, are permitted provided that the following conditions are met:

1. Redistributions of source code must retain the above copyright notice,
this list of conditions and the following disclaimer.

2. Redistributions in binary form must reproduce the above copyright notice,
this list of conditions and the following disclaimer in the documentation
and/or other materials provided with the distribution.

3. Neither the name of the copyright holder nor the names of its contributors
may be used to endorse or promote products derived from this software without
specific prior written permission.

THIS SOFTWARE IS PROVIDED BY THE COPYRIGHT HOLDERS AND CONTRIBUTORS "AS IS"
AND ANY EXPRESS OR IMPLIED WARRANTIES, INCLUDING, BUT NOT LIMITED TO, THE
IMPLIED WARRANTIES OF MERCHANTABILITY AND FITNESS FOR A PARTICULAR PURPOSE
ARE DISCLAIMED. IN NO EVENT SHALL THE COPYRIGHT HOLDER OR CONTRIBUTORS BE
LIABLE FOR ANY DIRECT, INDIRECT, INCIDENTAL, SPECIAL, EXEMPLARY, OR
CONSEQUENTIAL DAMAGES (INCLUDING, BUT NOT LIMITED TO, PROCUREMENT OF
SUBSTITUTE GOODS OR SERVICES; LOSS OF USE, DATA, OR PROFITS; OR BUSINESS
INTERRUPTION) HOWEVER CAUSED AND ON ANY THEORY OF LIABILITY, WHETHER IN
CONTRACT, STRICT LIABILITY, OR TORT (INCLUDING NEGLIGENCE OR OTHERWISE)
ARISING IN ANY WAY OUT OF THE USE OF THIS SOFTWARE, EVEN IF ADVISED OF THE
POSSIBILITY OF SUCH DAMAGE.

*/
package org.lockss.ws.test;

import com.fasterxml.jackson.databind.ObjectMapper;
import org.lockss.app.LockssApp;
import org.lockss.app.ServiceDescr;
import org.lockss.log.L4JLogger;
import org.lockss.spring.test.SpringLockssTestCase4;
import org.lockss.test.ConfigurationUtil;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.beans.factory.annotation.Qualifier;
import org.springframework.boot.CommandLineRunner;
import org.springframework.boot.test.context.TestConfiguration;
import org.springframework.boot.test.web.server.LocalServerPort;
import org.springframework.context.ApplicationContext;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Import;
import org.springframework.context.annotation.Primary;
import org.springframework.test.web.client.MockRestServiceServer;
import org.springframework.web.client.RestClient;

import javax.xml.namespace.QName;
import jakarta.xml.ws.BindingProvider;
import jakarta.xml.ws.Service;
import java.net.MalformedURLException;
import java.net.URL;
import java.util.*;

@Import(BaseSoapTest.MockRestClientConfiguration.class)
public abstract class BaseSoapTest extends SpringLockssTestCase4 {
  private static L4JLogger log = L4JLogger.getLogger();

  private static Map<ServiceDescr,String> endpointMap = new HashMap<>();
  private static Properties bindProps = new Properties();
  static {
    endpointMap.put(ServiceDescr.SVC_CONFIG, "http://localhost:1");
    endpointMap.put(ServiceDescr.SVC_REPO, "http://localhost:2");
    endpointMap.put(ServiceDescr.SVC_POLLER, "http://localhost:3");
    endpointMap.put(ServiceDescr.SVC_CRAWLER, "http://localhost:4");
    endpointMap.put(ServiceDescr.SVC_MD, "http://localhost:5");
  }

  static final String BINDINGS =
    "cfg=localhost:1;" +
    "repo=localhost:2;" +
    "poller=localhost:3;" +
    "crawler=localhost:4;" +
    "md=localhost:5";

  protected static final String USERNAME = "lockss-u";
  protected static final String PASSWORD = "lockss-p";
  protected static final String BASIC_AUTH_HASH = "Basic bG9ja3NzLXU6bG9ja3NzLXA=";
  protected static final ObjectMapper mapper = new ObjectMapper();



  /**
   * Provides a RestClient, used by the services in place of the production
   * one, whose requests are handled by a MockRestServiceServer.  It is a copy
   * of the production RestClient bean, so it has the same message converters,
   * including the multipart converter.
   */
  @TestConfiguration
  public static class MockRestClientConfiguration {
    private final RestClient.Builder mockRestClientBuilder;
    private final MockRestServiceServer mockRestServer;

    public MockRestClientConfiguration(
        @Qualifier("restClient") RestClient restClient) {
      // The server must be bound to the builder before the client is built
      mockRestClientBuilder = restClient.mutate();
      mockRestServer = MockRestServiceServer.bindTo(mockRestClientBuilder).build();
    }

    @Bean
    public MockRestServiceServer mockRestServer() {
      return mockRestServer;
    }

    @Bean
    @Primary
    public RestClient mockRestClient() {
      return mockRestClientBuilder.build();
    }
  }

  @LocalServerPort
  private int port;

  // The application Context used to specify the command line arguments to be
  // used for the tests.
  @Autowired
  ApplicationContext appCtx;

  protected void initBindings() throws MalformedURLException {
    ConfigurationUtil.addFromArgs(LockssApp.PARAM_SERVICE_BINDINGS, BINDINGS);
  }

  protected String getServiceEndpoint(ServiceDescr descr) {
    return endpointMap.get(descr);
  }

  @Autowired
  protected MockRestServiceServer mockRestServer;

  protected <T> T setUpProxyAndCommonTestEnv(String targetNamespace,
                                             String endpointName,
                                             String serviceName,
                                             Class<T> serviceClass)
      throws Exception {

    // Set up the temporary directory where the test data will reside.
    setUpTempDirectory(this.getClass().getCanonicalName());

    String wsdlEndpoint =
      "http://localhost:" + port + "/ws/" + endpointName + "?wsdl";

    Service srv = Service.create(new URL(wsdlEndpoint),
                                 new QName(targetNamespace, serviceName));
    T proxy = srv.getPort(serviceClass);

    // Add authentication headers for SOAP request
    BindingProvider bp = (BindingProvider) proxy;
    Map<String, Object> requestContext = bp.getRequestContext();
    requestContext.put(BindingProvider.USERNAME_PROPERTY, USERNAME);
    requestContext.put(BindingProvider.PASSWORD_PROPERTY, PASSWORD);

    // Clear the expectations and requests of any previous test
    mockRestServer.reset();

    // Start LockssDaemon, load config w/ service bindings
    List<String> cmdLineArgs = getCommandLineArguments();
    cmdLineArgs.add("-p");
    cmdLineArgs.add("test/config/lockss.txt");
    cmdLineArgs.add("-g");
    cmdLineArgs.add("demo");
    CommandLineRunner runner = appCtx.getBean(CommandLineRunner.class);
    runner.run(cmdLineArgs.toArray(new String[cmdLineArgs.size()]));
    initBindings();                     // must follow run()

    return proxy;
  }

  /** No-op: the production RestClient, and so the mock one, already has
   * the multipart/form-data converter */
  protected void setUpMultipartFormConverter() {
  }

  /**
   * Provides the standard command line arguments to start the server.
   *
   * @return a List<String> with the command line arguments.
   */
  // statup hangs without "-p <file>", not sure why
  protected List<String> getCommandLineArguments() {
    log.debug2("Invoked");

    List<String> cmdLineArgs = new ArrayList<String>();
    cmdLineArgs.add("-p");
    cmdLineArgs.add("test/config/lockss.txt");
    cmdLineArgs.add("-p");
    cmdLineArgs.add(getPlatformDiskSpaceConfigPath());
    log.debug2("cmdLineArgs = {}", cmdLineArgs);
    return cmdLineArgs;
  }
}
