package org.ihtsdo.buildcloud.config;

import jakarta.jms.ConnectionFactory;
import jakarta.jms.JMSException;
import jakarta.jms.Queue;
import liquibase.integration.spring.SpringLiquibase;
import org.apache.activemq.command.ActiveMQQueue;
import org.apache.activemq.command.ActiveMQTextMessage;
import org.hibernate.SessionFactory;
import org.ihtsdo.buildcloud.jira.JiraCloudClient;
import org.ihtsdo.otf.dao.s3.OfflineS3ClientImpl;
import org.ihtsdo.otf.dao.s3.S3Client;
import org.ihtsdo.otf.dao.s3.S3ClientFactory;
import org.ihtsdo.otf.dao.s3.S3ClientImpl;
import org.ihtsdo.otf.jms.MessagingHelper;
import org.ihtsdo.otf.naming.NamingConventionConfiguration;
import org.ihtsdo.otf.resourcemanager.ResourceManager;
import org.ihtsdo.snomed.util.rf2.schema.SchemaFactory;
import org.snomed.module.storage.ModuleStorageCoordinator;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.boot.autoconfigure.SpringBootApplication;
import org.springframework.boot.hibernate.autoconfigure.HibernateJpaAutoConfiguration;
import org.springframework.boot.context.properties.EnableConfigurationProperties;
import org.springframework.cache.Cache;
import org.springframework.cache.concurrent.ConcurrentMapCache;
import org.springframework.cache.support.SimpleCacheManager;
import org.springframework.context.annotation.*;
import org.springframework.core.io.ResourceLoader;
import org.springframework.core.task.AsyncTaskExecutor;
import org.springframework.data.jpa.repository.config.EnableJpaRepositories;
import org.springframework.jms.annotation.EnableJms;
import org.springframework.jms.config.DefaultJmsListenerContainerFactory;
import org.springframework.jms.core.JmsTemplate;
import org.springframework.jms.support.converter.JacksonJsonMessageConverter;
import org.springframework.jms.support.converter.MessageConverter;
import org.springframework.jms.support.converter.MessageType;
import org.springframework.orm.jpa.hibernate.HibernateTransactionManager;
import org.springframework.orm.jpa.hibernate.LocalSessionFactoryBean;
import org.springframework.orm.jpa.LocalContainerEntityManagerFactoryBean;
import org.springframework.orm.jpa.vendor.HibernateJpaVendorAdapter;
import org.springframework.scheduling.annotation.EnableAsync;
import org.springframework.scheduling.annotation.EnableScheduling;
import org.springframework.scheduling.concurrent.ThreadPoolTaskExecutor;
import org.springframework.security.task.DelegatingSecurityContextAsyncTaskExecutor;
import org.springframework.transaction.annotation.EnableTransactionManagement;
import software.amazon.awssdk.regions.providers.DefaultAwsRegionProviderChain;
import tools.jackson.databind.DeserializationFeature;
import tools.jackson.databind.MapperFeature;
import tools.jackson.databind.SerializationFeature;
import tools.jackson.databind.cfg.DateTimeFeature;
import tools.jackson.databind.json.JsonMapper;

import java.io.IOException;
import java.util.Arrays;

@SpringBootApplication(exclude = {
		HibernateJpaAutoConfiguration.class}
)
@PropertySource(value = "classpath:application.properties", encoding = "UTF-8")
@EnableConfigurationProperties
@ComponentScan(basePackages = {"org.ihtsdo.buildcloud"})
@Import(NamingConventionConfiguration.class)
@EnableJpaRepositories
@EnableJms
@EnableAsync
@EnableTransactionManagement
@EnableScheduling
public abstract class Config extends BaseConfiguration {

	private static final String CHANGE_LOG_PATH = "classpath:org/ihtsdo/srs/db/changelog/db.changelog-master.xml";

	private S3ClientFactory s3ClientFactory;

	@Primary
	@Bean
	public JsonMapper createObjectMapper() {
		return JsonMapper.builder()
				.enable(SerializationFeature.INDENT_OUTPUT)
				.configure(DeserializationFeature.FAIL_ON_UNKNOWN_PROPERTIES, false)
				// Jackson 3 defaults this to false (Jackson 2 defaulted to true); several entities/reports
				// expose a final Map/Collection field only via its getter, relying on deserialization
				// populating that existing instance in place rather than via a setter.
				.enable(MapperFeature.USE_GETTERS_AS_SETTERS)
				// Jackson 3 defaults this to false (Jackson 2 defaulted to true). Date and timestamp
				// fields were serialized as epoch millis; without this they become ISO-8601 strings.
				.enable(DateTimeFeature.WRITE_DATES_AS_TIMESTAMPS)
				// Jackson 3 defaults this to true (Jackson 2 defaulted to false), which would reorder every
				// JSON response's fields alphabetically. Disabled to preserve declaration-order output for
				// existing API consumers.
				.disable(MapperFeature.SORT_PROPERTIES_ALPHABETICALLY)
				.build();
	}

	@Bean
	public DelegatingSecurityContextAsyncTaskExecutor securityContextAsyncTaskExecutor(
			@Value("${delegate.security.context.async.task.executor.thread.pool.size:10}") final int threadPoolSize) {
		return new DelegatingSecurityContextAsyncTaskExecutor(getAsyncTaskExecutor(threadPoolSize));
	}

	@Bean
	public AsyncTaskExecutor getAsyncTaskExecutor(final int threadPoolSize) {
		final ThreadPoolTaskExecutor threadPoolTaskExecutor = new ThreadPoolTaskExecutor();
		threadPoolTaskExecutor.setCorePoolSize(threadPoolSize);
		return threadPoolTaskExecutor;
	}

	@Bean(name = "entityManagerFactory")
	public LocalContainerEntityManagerFactoryBean entityManagerFactory(
			@Value("${spring.datasource.driver-class-name}") final String driverClassName,
			@Value("${spring.datasource.url}") final String url,
			@Value("${spring.datasource.username}") final String username,
			@Value("${spring.datasource.password}") final String password,
			@Value("${spring.jpa.database-platform}") final String dialect)
	{
		LocalContainerEntityManagerFactoryBean bean=new LocalContainerEntityManagerFactoryBean();
		bean.setDataSource(getBasicDataSource(driverClassName, url, username, password));
		bean.setPackagesToScan("org.ihtsdo.buildcloud.core.entity");
		bean.setJpaVendorAdapter(new HibernateJpaVendorAdapter());
		return bean;
	}

	@Bean(name = "sessionFactory")
	public LocalSessionFactoryBean sessionFactory(
			@Value("${spring.datasource.driver-class-name}") final String driverClassName,
			@Value("${spring.datasource.url}") final String url,
			@Value("${spring.datasource.username}") final String username,
			@Value("${spring.datasource.password}") final String password,
			@Value("${spring.jpa.database-platform}") final String dialect) {
		return getSessionFactory(driverClassName, url, username, password, dialect);
	}

	@Bean
	public HibernateTransactionManager transactionManager(
			@Value("${spring.datasource.driver-class-name}") final String driverClassName,
			@Value("${spring.datasource.url}") final String url,
			@Value("${spring.datasource.username}") final String username,
			@Value("${spring.datasource.password}") final String password,
			@Autowired SessionFactory sessionFactory) {
		final HibernateTransactionManager transactionManager = new HibernateTransactionManager();
		transactionManager.setDataSource(getBasicDataSource(driverClassName, url, username, password));
		transactionManager.setSessionFactory(sessionFactory);
		return transactionManager;
	}

	@Bean
	public S3ClientFactory s3ClientFactory(@Value("${srs.build.s3.offline.directory}") final String directory) throws IOException {
		s3ClientFactory = new S3ClientFactory();
		s3ClientFactory.setOnlineImplementation(new S3ClientImpl(software.amazon.awssdk.services.s3.S3Client.builder().region(DefaultAwsRegionProviderChain.builder().build().getRegion()).build()));
		s3ClientFactory.setOfflineImplementation(new OfflineS3ClientImpl(directory));
		return s3ClientFactory;
	}

	@Bean
	public SpringLiquibase liquibase(@Value("${spring.datasource.driver-class-name}") final String driverClassName,
	                                 @Value("${spring.datasource.url}") final String url,
									 @Value("${spring.datasource.username}") final String username,
	                                 @Value("${spring.datasource.password}") final String password,
									 @Value("${srs.environment.shortname}") final String shortname) {
		final SpringLiquibase springLiquibase = new SpringLiquibase();
		springLiquibase.setDataSource(getBasicDataSource(driverClassName, url, username, password));
		springLiquibase.setChangeLog(CHANGE_LOG_PATH);
		springLiquibase.setContexts(shortname);
		return springLiquibase;
	}

	@Primary
	@Bean(name = "org.ihtsdo.otf.dao.s3.s3Client")
	@DependsOn("s3ClientFactory")
	public S3Client s3Client(@Value("${srs.build.offlineMode}") final boolean offlineMode) {
		return s3ClientFactory.getClient(offlineMode);
	}

	@Bean
	public SchemaFactory schemaFactory() {
		return new SchemaFactory();
	}

	@Bean
	public SimpleCacheManager cacheManager() {
		final SimpleCacheManager cacheManager = new SimpleCacheManager();
		cacheManager.setCaches(Arrays.asList(
				getCache("release-center-records"),
				getCache("global-roles"),
				getCache("published-releases"),
				getCache("code-system-roles")));
		return cacheManager;
	}

	private Cache getCache(final String name) {
		return new ConcurrentMapCache(name);
	}

	@Bean
	public Queue srsQueue(@Value("${srs.jms.queue.prefix}.build-jobs") final String queue) {
		return new ActiveMQQueue(queue);
	}

	@Bean
	public MessageConverter jacksonJmsMessageConverter() {
		JacksonJsonMessageConverter converter = new JacksonJsonMessageConverter();
		converter.setTargetType(MessageType.TEXT);
		converter.setTypeIdPropertyName("_type");
		return converter;
	}

	@Bean
	public MessagingHelper messagingHelper() {
		return new MessagingHelper();
	}

	@Bean
	public ActiveMQConnectionFactoryPrefetchCustomizer queuePrefetchCustomizer(@Value("${spring.activemq.queuePrefetch:1}") int queuePrefetch) {
		return new ActiveMQConnectionFactoryPrefetchCustomizer(queuePrefetch);
	}

	@Bean
	public JmsTemplate jmsTemplate(@Autowired ConnectionFactory connectionFactory) {
		return new JmsTemplate(connectionFactory);
	}

	@Bean
	public ActiveMQTextMessage buildStatusTextMessage(@Value("${srs.jms.queue.prefix}.build-job-status") final String queue) throws JMSException {
		return getActiveMQTextMessage(queue);
	}

	@Bean
	public JiraCloudClient jiraCloudClient(@Value("${jira.cloud.base-url}") String baseUrl, @Value("${jira.cloud.username}") String email, @Value("${jira.cloud.api-token}") String apiToken) {
		return new JiraCloudClient(baseUrl, email, apiToken);
	}

	@Bean
	public ResourceManager resourceManager(@Autowired ModuleStorageResourceConfig resourceConfiguration, @Autowired ResourceLoader cloudResourceLoader) {
		return new ResourceManager(resourceConfiguration, cloudResourceLoader);
	}

	@Bean
	public ModuleStorageCoordinator moduleStorageCoordinator(@Autowired ResourceManager resourceManager,  @Value("${module.storage.environment.shortname}") final String envShortname) {
        return switch (envShortname) {
            case "prod" -> ModuleStorageCoordinator.initProd(resourceManager);
            case "uat" -> ModuleStorageCoordinator.initUat(resourceManager);
            default -> ModuleStorageCoordinator.initDev(resourceManager);
        };
	}

	@Bean(name = "topicJmsListenerContainerFactory")
	public DefaultJmsListenerContainerFactory getTopicFactory(ConnectionFactory connectionFactory) {
		DefaultJmsListenerContainerFactory factory = new  DefaultJmsListenerContainerFactory();
		factory.setConnectionFactory(connectionFactory);
		factory.setSessionTransacted(true);
		factory.setPubSubDomain(true);
		return factory;
	}

	private ActiveMQTextMessage getActiveMQTextMessage(final String queue) throws JMSException {
		final ActiveMQTextMessage activeMQTextMessage = new ActiveMQTextMessage();
		activeMQTextMessage.setJMSReplyTo(new ActiveMQQueue(queue));
		return activeMQTextMessage;
	}
}
