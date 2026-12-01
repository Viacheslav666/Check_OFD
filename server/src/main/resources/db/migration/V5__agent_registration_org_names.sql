-- v2.2: регистрация агента из файла (постоянный ID агента) и названия юрлиц вместо ИНН.
ALTER TABLE agent ADD COLUMN agent_uid VARCHAR(64);
CREATE UNIQUE INDEX ux_agent_uid ON agent(agent_uid);

-- Названия юрлиц из ОФД (тег 1048), которые присылают агенты: ИНН -> название
CREATE TABLE org_name (
    inn        VARCHAR(12)  PRIMARY KEY,
    name       VARCHAR(500) NOT NULL,
    updated_at TIMESTAMP WITH TIME ZONE NOT NULL
);
